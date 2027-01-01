package xcore.agent;

import com.fs.starfarer.api.combat.ShipAIPlugin;
import com.fs.starfarer.combat.ai.AI;
import com.fs.starfarer.combat.entities.Ship;
import java.lang.invoke.*;

/**
 * One step of a modded ship AI that wraps the game's own AI. Such a mod can offer its step in two halves, so that the
 * game's AI in between runs on a worker while the mod's code stays on the game thread. xCORE finds the halves by name:
 * <pre>
 * public ShipAIPlugin xcoreBeginAdvance(float dt) // returns the AI to advance, or null for no step
 * public void xcoreEndAdvance(float dt)           // called once after a non-null result, even if that AI failed
 * </pre>
 * The mod needs no reference to xCORE. An AI without both methods runs on the game thread as a whole.
 */
final class SplitAi {
    private record Halves(MethodHandle begin, MethodHandle end) {}
    private static final ClassValue<Halves> HALVES = new ClassValue<>() {
        @Override protected Halves computeValue(Class<?> type) {
            try {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                return new Halves(
                    lookup.findVirtual(type, "xcoreBeginAdvance", MethodType.methodType(ShipAIPlugin.class, float.class))
                        .asType(MethodType.methodType(ShipAIPlugin.class, ShipAIPlugin.class, float.class)),
                    lookup.findVirtual(type, "xcoreEndAdvance", MethodType.methodType(void.class, float.class))
                        .asType(MethodType.methodType(void.class, ShipAIPlugin.class, float.class)));
            } catch (ReflectiveOperationException | LinkageError e) { return null; }
        }
    };

    private final ShipAIPlugin mod;
    private final Halves halves;
    private final AiPass.Group group;
    private final int slot;
    private ShipAIPlugin serial;
    private boolean open;
    /** True once the first half ran. The whole AI must then not be advanced again in this pass. */
    boolean begun;

    private SplitAi(ShipAIPlugin mod, Halves halves, AiPass.Group group) {
        this.mod = mod; this.halves = halves; this.group = group; slot = group.ai.size();
    }

    /** Null unless this AI offers both halves. The caller adds the AI to the group next. */
    static SplitAi of(AI ai, AiPass.Group group) {
        if (!(ai instanceof Ship.ShipAIWrapper wrapper) || wrapper.getAI() == null) return null;
        Halves halves = HALVES.get(wrapper.getAI().getClass());
        return halves == null ? null : new SplitAi(wrapper.getAI(), halves, group);
    }

    /** On the game thread, before the workers start. Puts the wrapped AI in the group instead of the mod's. */
    void begin(float dt) {
        begun = true;
        group.ai.set(slot, null);
        ShipAIPlugin inner;
        try { inner = (ShipAIPlugin) halves.begin.invokeExact(mod, dt); }
        catch (Throwable t) { throw AiPass.<RuntimeException>rethrow(t); }
        if (inner == null) return;
        open = true;
        if (inner instanceof AI ai && AiPass.PARALLEL.contains(inner.getClass().getName())) group.ai.set(slot, ai);
        else serial = inner;
    }

    /** On the game thread, after the workers finished and in the engine's ship order. */
    void end(float dt) {
        if (!open) return;
        if (serial != null) serial.advance(dt);
        open = false;
        try { halves.end.invokeExact(mod, dt); }
        catch (Throwable t) { throw AiPass.<RuntimeException>rethrow(t); }
    }

    /** Another AI failed on the game thread. Let the mod put its AI back without hiding that failure. */
    void abandon(float dt) {
        serial = null;
        try { end(dt); } catch (Throwable t) { System.err.println("XCORE could not finish a split AI step: " + t); }
    }
}
