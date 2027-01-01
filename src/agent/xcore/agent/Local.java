package xcore.agent;

import java.util.Arrays;

/** Everything a thread keeps for itself. Helpers and the game's thread find theirs without a ThreadLocal lookup. */
final class Local {
    /** Copies of the AI's static scratch fields. Index order is assigned by the patcher. */
    static final class Scratch {
        final Object[] o = new Object[8]; final float[] f = new float[8]; final boolean[] z = new boolean[8];
        Scratch(Scratch from) {
            if (from == null) return;
            System.arraycopy(from.f, 0, f, 0, 8); System.arraycopy(from.z, 0, z, 0, 8);
        }
    }
    /** What the static fields held when they were replaced. */
    static final Scratch INITIAL = new Scratch(null);

    final Scratch scratch = new Scratch(INITIAL);
    final View view = new View();
    final NearbySet.Table table = new NearbySet.Table();
    final Blockers blockers = new Blockers();

    private static final ThreadLocal<Local> OTHER = ThreadLocal.withInitial(Local::new);
    private static Local own;
    private static volatile Thread game;

    static Local get() {
        Thread t = Thread.currentThread();
        if (t instanceof AiPass.Worker w) return w.local;
        return t == game ? own : OTHER.get();
    }

    static boolean participant() {
        Thread t = Thread.currentThread();
        return t == game || t instanceof AiPass.Worker;
    }

    /** The thread that runs the battle. It keeps what it had so far. */
    static void game() {
        if (game == Thread.currentThread()) return;
        own = OTHER.get();
        game = Thread.currentThread();
    }

    /** Lets go of the last battle. Only while no AI is running. */
    void forget() { Arrays.fill(scratch.o, null); view.forget(); table.forget(); blockers.forget(); }
    static void forgetGame() { if (own != null) own.forget(); }
}
