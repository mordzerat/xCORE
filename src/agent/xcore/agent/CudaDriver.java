package xcore.agent;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

/** The CUDA driver owns the device allocation and module through a private context on one daemon. */
final class CudaDriver implements AutoCloseable {
    static final int CAPACITY = 1 << 20;
    static final int COMBAT_CAPACITY = 1 << 18; // 7 words per item fit the shared allocation
    private final Arena arena = Arena.ofConfined();
    private final Linker linker = Linker.nativeLinker();
    private final SymbolLookup symbols;
    private final MethodHandle destroy, upload, launch, download;
    private final MemorySegment context, function, cells, ranges, trade, staging, params, args;
    private final int gpu;
    private final long device;

    private MethodHandle bind(String name, MemoryLayout... args) {
        return linker.downcallHandle(symbols.find(name).orElseThrow(() -> new UnsatisfiedLinkError(name)),
                FunctionDescriptor.of(JAVA_INT, args));
    }

    private static void check(int code, String step) {
        if (code != 0) throw new IllegalStateException(step + " CUDA error " + code);
    }

    CudaDriver() throws Throwable {
        MemorySegment created = MemorySegment.NULL;
        MethodHandle cleanup = null;
        try {
            boolean windows = System.getProperty("os.name").startsWith("Windows");
            symbols = windows
                ? SymbolLookup.libraryLookup(Path.of(System.getenv("SystemRoot"), "System32", "nvcuda.dll"), arena)
                : SymbolLookup.libraryLookup("libcuda.so.1", arena);
            check((int)bind("cuInit", JAVA_INT).invokeExact(0), "init");
            MemorySegment slot = arena.allocate(ADDRESS);
            check((int)bind("cuDeviceGet", ADDRESS, JAVA_INT).invokeExact(slot, 0), "device");
            gpu = slot.get(JAVA_INT, 0);
            destroy = cleanup = bind("cuCtxDestroy_v2", ADDRESS);
            // CU_CTX_SCHED_BLOCKING_SYNC leaves CPU time to the campaign workers.
            check((int)bind("cuCtxCreate_v2", ADDRESS, JAVA_INT, JAVA_INT).invokeExact(slot, 4, gpu), "context");
            context = created = slot.get(ADDRESS, 0);
            check((int)bind("cuModuleLoadData", ADDRESS, ADDRESS).invokeExact(slot, arena.allocateFrom(PTX)), "module");
            MemorySegment module = slot.get(ADDRESS, 0);
            MethodHandle lookup = bind("cuModuleGetFunction", ADDRESS, ADDRESS, ADDRESS);
            function = kernel(lookup, slot, module, "distances");
            cells = kernel(lookup, slot, module, "cells");
            ranges = kernel(lookup, slot, module, "ranges");
            trade = kernel(lookup, slot, module, "trade");
            long bytes = 3L * CAPACITY * Float.BYTES;
            staging = arena.allocate(bytes, 8);
            check((int)bind("cuMemAlloc_v2", ADDRESS, JAVA_LONG).invokeExact(slot, bytes), "allocation");
            device = slot.get(JAVA_LONG, 0);
            upload = bind("cuMemcpyHtoD_v2", JAVA_LONG, ADDRESS, JAVA_LONG);
            download = bind("cuMemcpyDtoH_v2", ADDRESS, JAVA_LONG, JAVA_LONG);
            launch = bind("cuLaunchKernel", ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT,
                JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
            params = arena.allocate(24, 8);
            params.set(JAVA_LONG, 0, device);
            args = arena.allocate(ADDRESS, 5);
            args.setAtIndex(ADDRESS, 0, params);
            for (int i = 1; i < 5; i++) args.setAtIndex(ADDRESS, i, params.asSlice(4L + i * 4L));
        } catch (Throwable t) {
            if (created.address() != 0) dispose(cleanup, created);
            arena.close();
            throw t;
        }
    }

    // Optional identity lookup, performed only on the context owner after CUDA passes its self-tests.
    byte[] profileDevice() throws Throwable {
        MemorySegment id = arena.allocate(20, 4);
        String uuid = symbols.find("cuDeviceGetUuid_v2").isPresent() ? "cuDeviceGetUuid_v2" : "cuDeviceGetUuid";
        check((int)bind(uuid, ADDRESS, JAVA_INT).invokeExact(id, gpu), "device UUID");
        check((int)bind("cuDriverGetVersion", ADDRESS).invokeExact(id.asSlice(16)), "driver version");
        return id.toArray(JAVA_BYTE);
    }

    private MemorySegment kernel(MethodHandle lookup, MemorySegment slot, MemorySegment module, String name) throws Throwable {
        check((int)lookup.invokeExact(slot, module, arena.allocateFrom(name)), name);
        return slot.get(ADDRESS, 0);
    }

    void run(float[] xy, int n, float cx, float cy, float units, float[] out) throws Throwable {
        if (n <= 0 || n > CAPACITY || xy.length < n * 2 || out.length < n) throw new IllegalArgumentException();
        execute(function, xy, n, cx, cy, units, 2, 1);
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
        params.set(JAVA_INT, 12, first);
        params.set(JAVA_INT, 16, input.length);
        params.set(JAVA_INT, 20, base);
        runKernel(trade, rows-first, input.length*4L, result.length*4L);
        MemorySegment.copy(staging, JAVA_INT, 0, result, 0, result.length);
        return result;
    }

    private void execute(MemorySegment kernel, float[] input, int n, float cx, float cy, float units,
                         int inputs, int outputs) throws Throwable {
        MemorySegment.copy(input, 0, staging, JAVA_FLOAT, 0, n * inputs);
        params.set(JAVA_FLOAT, 12, cx);
        params.set(JAVA_FLOAT, 16, cy);
        params.set(JAVA_FLOAT, 20, units);
        runKernel(kernel, n, n * inputs * 4L, n * outputs * 4L);
    }

    private void runKernel(MemorySegment kernel, int n, long bytes, long read) throws Throwable {
        check((int)upload.invokeExact(device, staging, bytes), "upload");
        params.set(JAVA_INT, 8, n);
        check((int)launch.invokeExact(kernel, (n + 255) / 256, 1, 1, 256, 1, 1, 0,
            MemorySegment.NULL, args, MemorySegment.NULL), "launch");
        check((int)download.invokeExact(staging, device + bytes, read), "readback");
    }

    private static void dispose(MethodHandle destroy, MemorySegment context) {
        try { check((int)destroy.invokeExact(context), "cleanup"); }
        catch (Throwable t) { System.err.println("xCORE CUDA cleanup: " + t); }
    }

    public void close() {
        dispose(destroy, context);
        arena.close();
    }

    // Separate round-to-nearest instructions keep the Java float rounding at every step.
    private static final String PTX = """
        .version 7.0
        .target sm_75
        .address_size 64
        .visible .entry distances(.param .u64 base, .param .u32 n,
                                  .param .f32 cx, .param .f32 cy, .param .f32 units) {
            .reg .pred %p;
            .reg .b32 %r<6>;
            .reg .b64 %d<7>;
            .reg .f32 %f<12>;
            ld.param.u32 %r1, [n];
            mov.u32 %r2, %ctaid.x;
            mov.u32 %r3, %tid.x;
            mad.lo.u32 %r4, %r2, 256, %r3;
            setp.ge.u32 %p, %r4, %r1;
            @%p bra finish;
            ld.param.u64 %d1, [base];
            mul.wide.u32 %d2, %r4, 4;
            mul.wide.u32 %d3, %r1, 4;
            add.u64 %d4, %d1, %d2;
            add.u64 %d5, %d4, %d3;
            add.u64 %d6, %d5, %d3;
            ld.global.f32 %f1, [%d4];
            ld.global.f32 %f2, [%d5];
            ld.param.f32 %f3, [cx];
            ld.param.f32 %f4, [cy];
            ld.param.f32 %f5, [units];
            sub.rn.f32 %f6, %f3, %f1;
            sub.rn.f32 %f7, %f4, %f2;
            mul.rn.f32 %f8, %f6, %f6;
            mul.rn.f32 %f9, %f7, %f7;
            add.rn.f32 %f10, %f8, %f9;
            setp.eq.f32 %p, %f5, 0f00000000;
            @%p st.global.f32 [%d6], %f10;
            @%p bra finish;
            sqrt.rn.f32 %f11, %f10;
            div.rn.f32 %f11, %f11, %f5;
            st.global.f32 [%d6], %f11;
        finish:
            ret;
        }
        .visible .entry cells(.param .u64 base, .param .u32 n,
                              .param .f32 cx, .param .f32 cy, .param .f32 size) {
            .reg .pred %p;
            .reg .b32 %r<9>;
            .reg .b64 %d<7>;
            .reg .f32 %f<11>;
            ld.param.u32 %r1, [n];
            mov.u32 %r2, %ctaid.x;
            mov.u32 %r3, %tid.x;
            mad.lo.u32 %r4, %r2, 256, %r3;
            setp.ge.u32 %p, %r4, %r1;
            @%p bra done;
            ld.param.u64 %d1, [base];
            mul.wide.u32 %d2, %r4, 12;
            add.u64 %d3, %d1, %d2;
            ld.global.f32 %f1, [%d3];
            ld.global.f32 %f2, [%d3+4];
            ld.global.f32 %f3, [%d3+8];
            ld.param.f32 %f4, [cx];
            ld.param.f32 %f5, [cy];
            ld.param.f32 %f6, [size];
            sub.rn.f32 %f7, %f1, %f3;
            sub.rn.f32 %f8, %f2, %f3;
            add.rn.f32 %f9, %f1, %f3;
            add.rn.f32 %f10, %f2, %f3;
            div.rn.f32 %f7, %f7, %f6;
            div.rn.f32 %f8, %f8, %f6;
            div.rn.f32 %f9, %f9, %f6;
            div.rn.f32 %f10, %f10, %f6;
            add.rn.f32 %f7, %f4, %f7;
            add.rn.f32 %f8, %f5, %f8;
            add.rn.f32 %f9, %f4, %f9;
            add.rn.f32 %f10, %f5, %f10;
            cvt.rzi.s32.f32 %r5, %f7;
            cvt.rzi.s32.f32 %r6, %f8;
            cvt.rzi.s32.f32 %r7, %f9;
            cvt.rzi.s32.f32 %r8, %f10;
            mul.wide.u32 %d4, %r1, 12;
            mul.wide.u32 %d5, %r4, 16;
            add.u64 %d6, %d1, %d4;
            add.u64 %d6, %d6, %d5;
            st.global.s32 [%d6], %r5;
            st.global.s32 [%d6+4], %r6;
            st.global.s32 [%d6+8], %r7;
            st.global.s32 [%d6+12], %r8;
        done:
            ret;
        }
        .visible .entry ranges(.param .u64 base, .param .u32 n,
                               .param .f32 cx, .param .f32 cy, .param .f32 radius) {
            .reg .pred %p;
            .reg .b32 %r<6>;
            .reg .b64 %d<7>;
            .reg .f32 %f<7>;
            ld.param.u32 %r1, [n];
            mov.u32 %r2, %ctaid.x;
            mov.u32 %r3, %tid.x;
            mad.lo.u32 %r4, %r2, 256, %r3;
            setp.ge.u32 %p, %r4, %r1;
            @%p bra endrange;
            ld.param.u64 %d1, [base];
            mul.wide.u32 %d2, %r4, 12;
            add.u64 %d3, %d1, %d2;
            ld.global.f32 %f1, [%d3];
            ld.global.f32 %f2, [%d3+4];
            ld.global.f32 %f3, [%d3+8];
            ld.param.f32 %f4, [cx];
            ld.param.f32 %f5, [cy];
            ld.param.f32 %f6, [radius];
            sub.rn.f32 %f1, %f1, %f4;
            sub.rn.f32 %f2, %f2, %f5;
            add.rn.f32 %f3, %f6, %f3;
            mul.rn.f32 %f1, %f1, %f1;
            mul.rn.f32 %f2, %f2, %f2;
            mul.rn.f32 %f3, %f3, %f3;
            add.rn.f32 %f1, %f1, %f2;
            setp.le.f32 %p, %f1, %f3;
            selp.u32 %r5, 1, 0, %p;
            mul.wide.u32 %d4, %r1, 12;
            mul.wide.u32 %d5, %r4, 4;
            add.u64 %d6, %d1, %d4;
            add.u64 %d6, %d6, %d5;
            st.global.u32 [%d6], %r5;
        endrange:
            ret;
        }
        .visible .entry trade(.param .u64 base, .param .u32 n, .param .u32 first,
                              .param .u32 words, .param .u32 offset) {
            .reg .pred %p;
            .reg .b32 %r<16>;
            .reg .b64 %d<9>;
            ld.param.u32 %r1, [n];
            mov.u32 %r2, %ctaid.x;
            mov.u32 %r3, %tid.x;
            mad.lo.u32 %r4, %r2, 256, %r3;
            setp.ge.u32 %p, %r4, %r1;
            @%p bra done;
            ld.param.u64 %d1, [base];
            ld.param.u32 %r2, [first];
            add.u32 %r4, %r4, %r2;
            mul.wide.u32 %d2, %r4, 12;
            add.u64 %d2, %d1, %d2;
            ld.global.u32 %r5, [%d2];
            ld.global.u32 %r6, [%d2+4];
            ld.global.u32 %r7, [%d2+8];
            setp.eq.u32 %p, %r5, %r7;
            @%p bra done;
            mov.u32 %r8, %r6;
            ld.param.u32 %r9, [words];
            ld.param.u32 %r10, [offset];
            sub.u32 %r10, %r5, %r10;
            mul.wide.u32 %d3, %r9, 4;
            mul.wide.u32 %d4, %r10, 12;
            add.u64 %d4, %d4, %d3;
            add.u64 %d4, %d4, %d1;
            mul.wide.u32 %d5, %r5, 4;
            mul.wide.u32 %d6, %r8, 4;
            add.u64 %d5, %d5, %d1;
            add.u64 %d6, %d6, %d1;
            ld.global.u32 %r11, [%d5];
            ld.global.u32 %r12, [%d6];
        pair:
            min.u32 %r13, %r11, %r12;
            st.global.u32 [%d4], %r5;
            st.global.u32 [%d4+4], %r8;
            st.global.u32 [%d4+8], %r13;
            add.u64 %d4, %d4, 12;
            sub.u32 %r11, %r11, %r13;
            sub.u32 %r12, %r12, %r13;
            setp.ne.u32 %p, %r11, 0;
            @%p bra buyer;
            add.u32 %r5, %r5, 1;
            setp.eq.u32 %p, %r5, %r6;
            @%p bra stop;
            add.u64 %d5, %d5, 4;
            ld.global.u32 %r11, [%d5];
        buyer:
            setp.ne.u32 %p, %r12, 0;
            @%p bra pair;
            add.u32 %r8, %r8, 1;
            setp.eq.u32 %p, %r8, %r7;
            @%p bra stop;
            add.u64 %d6, %d6, 4;
            ld.global.u32 %r12, [%d6];
            bra pair;
        stop:
            mov.u32 %r14, 0;
            st.global.u32 [%d4+8], %r14;
        done:
            ret;
        }
        """;
}
