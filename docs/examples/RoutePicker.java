import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One picker per panel. Call refresh and close on the game thread. */
public final class RoutePicker {
    public record Route(String id, int reward, int fuelCost) {}

    private long revision;
    private Optional<Runnable> cancel = Optional.empty();

    /** Returns true if queued, false if the result was shown immediately. */
    public boolean refresh(boolean xcoreEnabled, List<Route> options, Consumer<String> show) {
        close();
        long request = revision;
        List<Route> snapshot = List.copyOf(options);
        // This is the only code that runs on a worker. It captures only the snapshot.
        Supplier<String> pick = () -> snapshot.stream()
                .max(Comparator.comparingLong(r -> (long) r.reward() - r.fuelCost()))
                .map(Route::id).orElse("No route");
        Consumer<String> display = result -> {
            if (revision != request) return;
            cancel = Optional.empty();
            show.accept(result);
        };

        if (xcoreEnabled && JobsBridge.available()) {
            cancel = JobsBridge.submit(pick, display);
            if (cancel.isPresent()) return true;
        }
        display.accept(pick.get());
        return false;
    }

    public void close() {
        revision++;
        cancel.ifPresent(Runnable::run);
        cancel = Optional.empty();
    }

    public static void main(String[] args) {
        var routes = List.of(new Route("Near", 100, 10), new Route("Far", 120, 45));
        boolean enabled = args.length > 0 && Boolean.parseBoolean(args[0]);
        new RoutePicker().refresh(enabled, routes, System.out::println);
    }
}

/** Only this class links to xCORE. Its public-facing signatures use JDK types. */
final class JobsBridge {
    static boolean available() {
        try {
            return xcore.XCoreJobs.apiVersion() == 1;
        } catch (NoClassDefFoundError unavailable) {
            // xCORE 1.0.0 lacks this class. Only the version check uses this fallback.
            return false;
        }
    }

    static Optional<Runnable> submit(Supplier<String> pick, Consumer<String> display) {
        return xcore.XCoreJobs.trySubmit("my_mod", pick::get, display,
                error -> display.accept("Route scoring failed")).map(job -> job::cancel);
    }
}
