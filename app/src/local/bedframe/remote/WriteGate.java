package local.bedframe.remote;

import local.bedframe.remote.Protocol.Command;

/** Single-threaded. A missed 100 ms tick is discarded, never queued. */
final class WriteGate {
    interface Port {
        long now();
        void schedule(Runnable task, long delayMs);
        void cancel(Runnable task);
        boolean write(Command cmd);
        void fault(String message);
        void limitReached();
    }

    private final Port port;
    private Command held;
    private long until;
    private boolean pending;
    private final Runnable tick = this::repeat;
    private final Runnable limit = this::expire;
    private final Runnable timeout = () -> fail("写入超时");

    WriteGate(Port port) { this.port = port; }

    boolean begin(Command cmd) {
        if (pending || held != null) return false;
        if (cmd.direction()) {
            held = cmd;
            until = port.now() + 15000;
            port.schedule(limit, 15000);
            port.schedule(tick, 100);
        }
        return issue(cmd);
    }

    private boolean issue(Command cmd) {
        pending = true;
        port.schedule(timeout, 1500);
        if (port.write(cmd)) return true;
        fail("写入失败");
        return false;
    }

    private void repeat() {
        if (held == null) return;
        if (port.now() >= until) { expire(); return; }
        if (!pending && !issue(held)) return;
        port.schedule(tick, 100);
    }

    private void expire() {
        if (held == null) return;
        release();
        port.limitReached();
    }

    void release() {
        held = null;
        port.cancel(tick);
        port.cancel(limit);
        // A release cannot cancel an ATT write already in flight.
    }

    boolean complete(boolean success) {
        if (!pending || !success) {
            fail("写入应答异常");
            return false;
        }
        port.cancel(timeout);
        pending = false;
        return true;
    }

    void reset() {
        release();
        port.cancel(timeout);
        pending = false;
    }

    private void fail(String message) {
        reset();
        port.fault(message);
    }
}
