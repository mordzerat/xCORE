package xcore.agent;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * Runs the kernels on one graphics card through the OpenCL library that comes with its driver.
 * One daemon owns this object. Java's single precision results are the reference, so the kernels must match them exactly.
 */
final class GpuDriver implements AutoCloseable {
    static final int CAPACITY = 1 << 20;
    static final int COMBAT_CAPACITY = 1 << 18; // 7 words per item fit the shared allocation
    private static final long BYTES = 3L * CAPACITY * Float.BYTES;
    private static final int GROUP = 64;
    /** Test aids: part of a device name to choose it, and the double precision path for cards without exact square roots. */
    private static final String CHOICE = System.getProperty("xcore.opencl.device", "").toLowerCase(Locale.ROOT);
    private static final boolean WIDE = Boolean.getBoolean("xcore.opencl.wide");

    // OpenCL 1.2 constants from cl.h
    private static final long TYPE_GPU = 4;
    private static final int GROUP_SIZE = 0x1004, MAX_ALLOCATION = 0x1010, SINGLE_FP = 0x101B, MEMORY = 0x101F,
            LITTLE_ENDIAN = 0x1026, AVAILABLE = 0x1027, COMPILER = 0x1028, NAME = 0x102B, VENDOR = 0x102C,
            DRIVER = 0x102D, VERSION = 0x102F, DOUBLE_FP = 0x1032, SHARED_MEMORY = 0x1035,
            CONTEXT_PLATFORM = 0x1084, BUILD_LOG = 0x1183;
    private static final long ROUND_TO_NEAREST = 1 << 2, EXACT_DIVIDE_SQRT = 1 << 7;

    /** There is no further device to try. */
    static final class NoDevice extends Exception {
        NoDevice(String reason) { super(reason, null, false, false); }
        @Override public String toString() { return getMessage(); }
    }

    private record Device(MemorySegment platform, MemorySegment id, boolean shared, long memory, String name) {}
    private record Owned(MethodHandle release, MemorySegment object) {}

    private final Arena arena = Arena.ofConfined();
    private final Linker linker = Linker.nativeLinker();
    private final Deque<Owned> owned = new ArrayDeque<>();
    private final MemorySegment device, queue, buffer, staging, params, kernelSlot, global, local;
    private final MemorySegment distances, cells, ranges, trade;
    private final MethodHandle deviceInfo, setArgument, write, launch, read;
    private SymbolLookup symbols;
    final String name;

    private MethodHandle bind(String function, MemoryLayout result, MemoryLayout... args) {
        return linker.downcallHandle(symbols.find(function).orElseThrow(() -> new UnsatisfiedLinkError(function)),
                FunctionDescriptor.of(result, args));
    }

    private static void check(int code, String step) {
        if (code != 0) throw new IllegalStateException("OpenCL " + step + " error " + code);
    }

    private static SymbolLookup library(Arena arena) throws NoDevice {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        try {
            if (windows) return SymbolLookup.libraryLookup(Path.of(System.getenv("SystemRoot"), "System32", "OpenCL.dll"), arena);
            // Distributions install the first name with a driver, and some only the second with a development package.
            try { return SymbolLookup.libraryLookup("libOpenCL.so.1", arena); }
            catch (IllegalArgumentException missing) { return SymbolLookup.libraryLookup("libOpenCL.so", arena); }
        } catch (IllegalArgumentException missing) {
            throw new NoDevice("no OpenCL driver installed");
        }
    }

    /** @param rank 0 for the preferred graphics card, 1 for the next one and so on */
    GpuDriver(int rank) throws Throwable {
        try {
            symbols = library(arena);
            deviceInfo = bind("clGetDeviceInfo", JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS, ADDRESS);
            List<Device> devices = devices();
            if (rank >= devices.size()) throw new NoDevice("no supported OpenCL graphics card");
            Device chosen = devices.get(rank);
            device = chosen.id;
            name = chosen.name;
            String options = options();

            MemorySegment error = arena.allocate(JAVA_INT), slot = arena.allocate(ADDRESS);
            slot.set(ADDRESS, 0, device);
            MemorySegment properties = arena.allocate(JAVA_LONG, 3);
            properties.setAtIndex(JAVA_LONG, 0, CONTEXT_PLATFORM);
            properties.setAtIndex(JAVA_LONG, 1, chosen.platform.address());
            MemorySegment context = own("clReleaseContext", (MemorySegment)bind("clCreateContext", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
                .invokeExact(properties, 1, slot, MemorySegment.NULL, MemorySegment.NULL, error), error, "context");
            queue = own("clReleaseCommandQueue", (MemorySegment)bind("clCreateCommandQueue", ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS)
                .invokeExact(context, device, 0L, error), error, "queue");
            MemorySegment source = arena.allocate(ADDRESS);
            source.set(ADDRESS, 0, arena.allocateFrom(SOURCE));
            MemorySegment program = own("clReleaseProgram", (MemorySegment)bind("clCreateProgramWithSource", ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
                .invokeExact(context, 1, source, MemorySegment.NULL, error), error, "program");
            int built = (int)bind("clBuildProgram", JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
                .invokeExact(program, 1, slot, arena.allocateFrom(options), MemorySegment.NULL, MemorySegment.NULL);
            if (built != 0) throw new IllegalStateException("OpenCL build error " + built + ": " + buildLog(program));
            MethodHandle create = bind("clCreateKernel", ADDRESS, ADDRESS, ADDRESS, ADDRESS);
            distances = kernel(create, program, "distances", error);
            cells = kernel(create, program, "cells", error);
            ranges = kernel(create, program, "ranges", error);
            trade = kernel(create, program, "trade", error);
            buffer = own("clReleaseMemObject", (MemorySegment)bind("clCreateBuffer", ADDRESS, ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS)
                .invokeExact(context, 1L, BYTES, MemorySegment.NULL, error), error, "allocation"); // CL_MEM_READ_WRITE

            setArgument = bind("clSetKernelArg", JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS);
            write = bind("clEnqueueWriteBuffer", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
            read = bind("clEnqueueReadBuffer", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
            launch = bind("clEnqueueNDRangeKernel", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
            staging = arena.allocate(BYTES, 64);
            params = arena.allocate(16, 8); // the item count, then three values the kernel defines
            kernelSlot = arena.allocate(ADDRESS);
            kernelSlot.set(ADDRESS, 0, buffer);
            for (MemorySegment kernel : new MemorySegment[]{distances, cells, ranges, trade})
                check((int)setArgument.invokeExact(kernel, 0, ADDRESS.byteSize(), kernelSlot), "buffer argument");
            global = arena.allocate(JAVA_LONG);
            local = arena.allocate(JAVA_LONG);
            local.set(JAVA_LONG, 0, GROUP);
        } catch (Throwable t) {
            release();
            throw t;
        }
    }

    private MemorySegment own(String release, MemorySegment object, MemorySegment error, String step) {
        check(error.get(JAVA_INT, 0), step);
        owned.push(new Owned(bind(release, JAVA_INT, ADDRESS), object));
        return object;
    }

    private MemorySegment kernel(MethodHandle create, MemorySegment program, String entry, MemorySegment error) throws Throwable {
        return own("clReleaseKernel", (MemorySegment)create.invokeExact(program, arena.allocateFrom(entry), error), error, entry);
    }

    /** Graphics cards that can hold the shared buffer. Cards with their own memory come first, then those with more of it. */
    private List<Device> devices() throws Throwable {
        MethodHandle platforms = bind("clGetPlatformIDs", JAVA_INT, JAVA_INT, ADDRESS, ADDRESS);
        MethodHandle ids = bind("clGetDeviceIDs", JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS);
        MemorySegment count = arena.allocate(JAVA_INT), list = arena.allocate(ADDRESS, 32), found = arena.allocate(ADDRESS, 32);
        // The loader reports an error when no driver is registered with it.
        if ((int)platforms.invokeExact(32, list, count) != 0) return List.of();
        int vendors = Math.min(32, count.get(JAVA_INT, 0));
        List<Device> devices = new ArrayList<>();
        for (int p = 0; p < vendors; p++) {
            MemorySegment platform = list.getAtIndex(ADDRESS, p);
            if ((int)ids.invokeExact(platform, TYPE_GPU, 32, found, count) != 0) continue;
            int cards = Math.min(32, count.get(JAVA_INT, 0));
            for (int d = 0; d < cards; d++) {
                MemorySegment id = found.getAtIndex(ADDRESS, d);
                String name = text(id, NAME);
                if (flag(id, AVAILABLE) && flag(id, COMPILER) && flag(id, LITTLE_ENDIAN)
                        && number(id, MAX_ALLOCATION) >= BYTES && number(id, GROUP_SIZE) >= GROUP
                        && name.toLowerCase(Locale.ROOT).contains(CHOICE))
                    devices.add(new Device(platform, id, flag(id, SHARED_MEMORY), number(id, MEMORY), name));
            }
        }
        devices.sort(Comparator.comparing(Device::shared).thenComparing(Comparator.comparingLong(Device::memory).reversed()));
        return devices;
    }

    /**
     * OpenCL lets a card round single precision division and square roots loosely unless asked not to. Cards that cannot
     * comply calculate those two steps in double precision, which gives the same single precision result.
     */
    private String options() throws Throwable {
        long single = number(device, SINGLE_FP);
        if ((single & ROUND_TO_NEAREST) == 0) throw new IllegalStateException(name + " does not round to nearest");
        if ((single & EXACT_DIVIDE_SQRT) != 0 && !WIDE) return "-cl-fp32-correctly-rounded-divide-sqrt";
        if (number(device, DOUBLE_FP) != 0) return "-DWIDE";
        throw new IllegalStateException(name + " cannot match Java's square roots");
    }

    private long number(MemorySegment id, int what) throws Throwable {
        MemorySegment value = arena.allocate(JAVA_LONG); // zeroed, so shorter little-endian values read correctly
        int code = (int)deviceInfo.invokeExact(id, what, 8L, value, MemorySegment.NULL);
        return code == 0 ? value.get(JAVA_LONG, 0) : 0;
    }

    private boolean flag(MemorySegment id, int what) throws Throwable { return (int)number(id, what) != 0; }

    private String text(MemorySegment id, int what) throws Throwable {
        MemorySegment value = arena.allocate(1024);
        int code = (int)deviceInfo.invokeExact(id, what, 1023L, value, MemorySegment.NULL);
        return code == 0 ? value.getString(0).strip() : "unknown";
    }

    private String buildLog(MemorySegment program) throws Throwable {
        MemorySegment size = arena.allocate(JAVA_LONG);
        MethodHandle info = bind("clGetProgramBuildInfo", JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS, ADDRESS);
        if ((int)info.invokeExact(program, device, BUILD_LOG, 0L, MemorySegment.NULL, size) != 0) return "no log";
        MemorySegment log = arena.allocate(size.get(JAVA_LONG, 0) + 1);
        if ((int)info.invokeExact(program, device, BUILD_LOG, size.get(JAVA_LONG, 0), log, MemorySegment.NULL) != 0) return "no log";
        String text = log.getString(0).strip();
        return text.length() > 600 ? text.substring(0, 600) : text;
    }

    /** Identifies the card and its driver for the routing profile. */
    byte[] profileDevice() throws Throwable {
        return String.join("|", "OpenCL", text(device, VENDOR), name, text(device, VERSION), text(device, DRIVER),
                Long.toString(number(device, MEMORY))).getBytes(StandardCharsets.UTF_8);
    }

    void run(float[] xy, int n, float cx, float cy, float units, float[] out) throws Throwable {
        if (n <= 0 || n > CAPACITY || xy.length < n * 2 || out.length < n) throw new IllegalArgumentException();
        execute(distances, xy, n, cx, cy, units, 2, 1);
        MemorySegment.copy(staging, JAVA_FLOAT, 0, out, 0, n);
    }

    void combat(boolean grid, float[] xyz, int n, float cx, float cy, float scale, int[] out) throws Throwable {
        int width = grid ? 4 : 1;
        if (n <= 0 || n > COMBAT_CAPACITY || xyz.length < 3*n || out.length < width*n)
            throw new IllegalArgumentException();
        execute(grid ? cells : ranges, xyz, n, cx, cy, scale, 3, width);
        MemorySegment.copy(staging, JAVA_INT, 0, out, 0, width*n);
    }

    int[] trade(int[] input, int rows, int first) throws Throwable {
        if (first < 0 || first >= rows || rows > input.length/3 || input.length > CAPACITY/2)
            throw new IllegalArgumentException();
        int base = input[3*first], last = base;
        for (int i = first; i < rows; i++) {
            int lo = input[3*i], mid = input[3*i+1], hi = input[3*i+2];
            if (lo != last || lo < 3*rows || hi > input.length
                || !(lo == mid && mid == hi || lo < mid && mid < hi)) throw new IllegalArgumentException();
            last = hi;
        }
        if (last != input.length) throw new IllegalArgumentException();
        int[] result = new int[3*(input.length-base)];
        if (result.length == 0) return result;
        MemorySegment.copy(input, 0, staging, JAVA_INT, 0, input.length);
        params.set(JAVA_INT, 4, first);
        params.set(JAVA_INT, 8, input.length);
        params.set(JAVA_INT, 12, base);
        runKernel(trade, rows-first, input.length*4L, result.length*4L);
        MemorySegment.copy(staging, JAVA_INT, 0, result, 0, result.length);
        return result;
    }

    private void execute(MemorySegment kernel, float[] input, int n, float cx, float cy, float units,
                         int inputs, int outputs) throws Throwable {
        MemorySegment.copy(input, 0, staging, JAVA_FLOAT, 0, n * inputs);
        params.set(JAVA_FLOAT, 4, cx);
        params.set(JAVA_FLOAT, 8, cy);
        params.set(JAVA_FLOAT, 12, units);
        runKernel(kernel, n, n * inputs * 4L, n * outputs * 4L);
    }

    private void runKernel(MemorySegment kernel, int n, long bytes, long output) throws Throwable {
        params.set(JAVA_INT, 0, n);
        for (int i = 0; i < 4; i++)
            check((int)setArgument.invokeExact(kernel, i + 1, 4L, params.asSlice(i * 4L, 4)), "argument");
        global.set(JAVA_LONG, 0, (n + GROUP - 1) / GROUP * (long)GROUP);
        // The queue keeps this order. Staging stays untouched until the final read, which waits for all three.
        check((int)write.invokeExact(queue, buffer, 0, 0L, bytes, staging, 0, MemorySegment.NULL, MemorySegment.NULL), "upload");
        check((int)launch.invokeExact(queue, kernel, 1, MemorySegment.NULL, global, local, 0, MemorySegment.NULL, MemorySegment.NULL), "launch");
        check((int)read.invokeExact(queue, buffer, 1, bytes, output, staging, 0, MemorySegment.NULL, MemorySegment.NULL), "readback");
    }

    private void release() {
        for (Owned o; (o = owned.poll()) != null; ) {
            try { check((int)o.release.invokeExact(o.object), "cleanup"); }
            catch (Throwable t) { System.err.println("xCORE GPU cleanup: " + t); }
        }
        arena.close();
    }

    public void close() { release(); }

    // Inputs fill the start of the buffer and the results follow them. Fused multiply-adds would round once
    // where Java rounds twice, so they are off.
    private static final String SOURCE = """
        #pragma OPENCL FP_CONTRACT OFF
        #ifdef WIDE
        #pragma OPENCL EXTENSION cl_khr_fp64 : enable
        // Compilers shorten (float)sqrt((double)x) to the loose single precision step. The offset is zero,
        // but only known at run time, so the double result has to exist before it is rounded.
        double keep(double v) { return as_double(as_ulong(v) ^ (ulong)get_global_offset(0)); }
        #define DIVIDE(a, b) ((float)keep((double)(a) / (double)(b)))
        #define ROOT(a) ((float)keep(sqrt((double)(a))))
        #else
        #define DIVIDE(a, b) ((a) / (b))
        #define ROOT(a) sqrt(a)
        #endif

        // Java's conversion: toward zero, clamped to the int range, NaN becomes zero.
        int whole(float v) { return isnan(v) ? 0 : convert_int_sat_rtz(v); }

        __kernel void distances(__global float *data, uint n, float cx, float cy, float units) {
            uint i = get_global_id(0);
            if (i >= n) return;
            float dx = cx - data[i], dy = cy - data[n + i];
            float xx = dx * dx, yy = dy * dy;
            float squared = xx + yy;
            if (units == 0.0f) { data[2 * n + i] = squared; return; }
            float root = ROOT(squared);
            data[2 * n + i] = DIVIDE(root, units);
        }

        __kernel void cells(__global float *data, uint n, float cx, float cy, float size) {
            uint i = get_global_id(0);
            if (i >= n) return;
            float x = data[3 * i], y = data[3 * i + 1], r = data[3 * i + 2];
            float left = x - r, low = y - r, right = x + r, high = y + r;
            float a = DIVIDE(left, size), b = DIVIDE(low, size), c = DIVIDE(right, size), d = DIVIDE(high, size);
            __global int *out = (__global int *)data + 3 * n + 4 * i;
            out[0] = whole(cx + a);
            out[1] = whole(cy + b);
            out[2] = whole(cx + c);
            out[3] = whole(cy + d);
        }

        __kernel void ranges(__global float *data, uint n, float cx, float cy, float radius) {
            uint i = get_global_id(0);
            if (i >= n) return;
            float dx = data[3 * i] - cx, dy = data[3 * i + 1] - cy, reach = radius + data[3 * i + 2];
            float xx = dx * dx, yy = dy * dy, limit = reach * reach;
            float squared = xx + yy;
            __global int *out = (__global int *)data;
            out[3 * n + i] = squared <= limit ? 1 : 0;
        }

        // Each row lists its sellers, then its buyers. Rows write separate parts of the output.
        __kernel void trade(__global uint *data, uint n, uint first, uint words, uint base) {
            uint i = get_global_id(0);
            if (i >= n) return;
            uint row = 3 * (first + i);
            uint seller = data[row], middle = data[row + 1], end = data[row + 2], buyer = middle;
            if (seller == end) return;
            __global uint *out = data + words + 3 * (seller - base);
            uint supply = data[seller], demand = data[buyer];
            for (;;) {
                uint amount = min(supply, demand);
                out[0] = seller;
                out[1] = buyer;
                out[2] = amount;
                out += 3;
                supply -= amount;
                demand -= amount;
                if (supply == 0) {
                    if (++seller == middle) break;
                    supply = data[seller];
                }
                if (demand == 0) {
                    if (++buyer == end) break;
                    demand = data[buyer];
                }
            }
            out[2] = 0;
        }
        """;
}
