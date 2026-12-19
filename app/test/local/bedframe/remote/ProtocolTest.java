package local.bedframe.remote;

import java.nio.charset.StandardCharsets;
import java.util.*;
import static local.bedframe.remote.Protocol.*;
import static local.bedframe.remote.Protocol.Command.*;

public final class ProtocolTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + (checks + 1));
        checks++;
    }

    private static byte[] hex(String text) {
        byte[] b = new byte[text.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(text.substring(i*2, i*2+2), 16);
        return b;
    }

    public static void main(String[] args) {
        String[] codes = "Q a b c d e G M rL lL jL oL iL nL kL mL qL w3 w6 w7 w8 w2 w1".split(" ");
        check(codes.length == Command.values().length);
        int i = 0;
        for (Command cmd : Command.values()) {
            String code = codes[i++];
            check(Arrays.equals(cmd.encode(), ("BLE," + code).getBytes(StandardCharsets.US_ASCII)));
            check(cmd.direction() == code.matches("[a-d]"));
        }

        Status s = decodeA1(hex("A108008401000003112626CBCB0000003C000000"));
        check(!s.lyingFlat && s.voice && !s.autoSnore && !s.snore && !s.light && s.wifi);
        check(!s.playing && !s.bluetoothMusic && s.volume == 3 && !s.assist);
        check(!s.leftHeat.enabled && !s.rightHeat.enabled && s.leftHeat.halfHour && s.rightHeat.halfHour);
        check(s.leftHeat.setTemperature == 38 && s.rightHeat.probe == Probe.UNCONFIGURED);
        check(s.leftHeat.timerHours == 12 && s.rightHeat.timerHours == 3);
        s = decodeA1(hex("A109008401000003112626CBCB0000003C000000"));
        check(s.lyingFlat && s.voice && !s.rightFlat);
        s = decodeA1(hex("A10800840100000C112626CBCB00000039000000"));
        check(s.playing && !s.bluetoothMusic && s.volume == 4);
        s = decodeA1(hex("A108008401000023112626CBCB00000039000000"));
        check(!s.playing && s.bluetoothMusic && s.volume == 3);

        byte[] flags = hex("A1D27FB3C08FF06F012627C9CAAABBCC2143FEFF");
        s = decodeA1(flags);
        flags[14] = 0;
        check(s.raw(13) == 170 && s.raw(14) == 187 && s.raw(15) == 204);
        check(s.wakeTimer && s.rightFlat && s.heartLeft && s.heartRight && !s.voice);
        check(s.circulation && s.zeroG && s.sleep && s.autoSnore && s.rightCirculation && s.rightZeroG && s.rightSleep);
        check(s.maternity && s.movie && s.rightMaternity && s.rightMovie && s.wifi);
        check(s.light && s.snore && s.rightSnore && s.yoga && s.rightYoga);
        check(s.customL && s.customR && s.customLL && s.customRR);
        check(s.assist && s.bluetoothMusic && s.volume == 7 && s.playing);
        check(s.leftHeat.enabled && s.rightHeat.enabled && s.leftHeat.halfHour && !s.rightHeat.halfHour);
        check(s.leftHeat.probe == Probe.OPEN && s.rightHeat.probe == Probe.SHORT);
        check(s.leftHeat.addHeatingHours == 3 && s.rightHeat.addHeatingHours == 4);
        check(s.leftHeat.addHeatingMinutes == 254 && s.rightHeat.addHeatingMinutes == 255);
        byte[] separate = new byte[20];
        separate[0] = (byte) 0xa1;
        separate[2] = 8;
        check(decodeA1(separate).autoSnore && !decodeA1(separate).snore);
        separate[2] = 0;
        separate[5] = 2;
        check(!decodeA1(separate).autoSnore && decodeA1(separate).snore);

        Position p = decodeA8(hex("A81D006700"));
        check(p.headRaw == 29 && p.legRaw == 103);
        check(decodeA8(hex("A880010000")).headRaw == 384);
        check(decodeA8(hex("A81C00F401")).legRaw == 500);
        check(decodeA8(hex("A8FFFF0080")).legRaw == 32768);
        check(decodeA8(hex("A8FFFF0080")).headRaw == 65535);
        check(decodeA1(null) == null && decodeA8(null) == null);
        check(decodeA1(new byte[20]) == null && decodeA8(new byte[5]) == null);
        check(decodeA8(hex("A80100")) == null && decodeA8(hex("A80100000000")) == null);
        check(decodeA1(Arrays.copyOf(flags, 19)) == null && decodeA1(Arrays.copyOf(flags, 21)) == null);
        System.out.println("ProtocolTest: " + checks + " checks passed");
        testCandidates();
        testWrites();
        System.out.println("WriteGate simulation passed. Total: " + checks + " checks");
    }

    private static void testCandidates() {
        Candidates scan = new Candidates();
        scan.update("A", "0000XXXX", -95, false);
        scan.update("B", null, -60, false);
        scan.update("C", "", -85, false);
        scan.update("D", null, -98, true);
        scan.update("E", "0000XXXX", -65, false);
        List<Candidates.Entry> rows = scan.visible();
        check(rows.size() == 4 && rows.get(0).address.equals("D"));
        check(rows.get(1).address.equals("B") && rows.get(2).address.equals("E"));
        check(rows.get(3).address.equals("A"));
        scan.update("D", "bed", -90, false);
        scan.update("A", null, -45, false);
        rows = scan.visible();
        check(rows.get(0).advertised && rows.get(0).name.equals("bed"));
        check(rows.get(1).name.equals("0000XXXX") && rows.get(1).rssi == -45);
        scan.clear();
        check(scan.visible().isEmpty());
    }

    private static final class Fake implements WriteGate.Port {
        final Map<Runnable,Long> events = new LinkedHashMap<>();
        final WriteGate gate = new WriteGate(this);
        long time;
        int writes, faults, limits;
        boolean accept = true;
        public long now() { return time; }
        public void schedule(Runnable task, long delay) { events.put(task, time + delay); }
        public void cancel(Runnable task) { events.remove(task); }
        public boolean write(Command cmd) { writes++; return accept; }
        public void fault(String reason) { faults++; }
        public void limitReached() { limits++; }
        void advance(long ms) {
            long target = time + ms;
            while (!events.isEmpty()) {
                Runnable task = Collections.min(events.entrySet(), Map.Entry.comparingByValue()).getKey();
                if (events.get(task) > target) break;
                time = events.remove(task);
                task.run();
            }
            time = target;
        }
    }

    private static void testWrites() {
        Fake f = new Fake();
        check(f.gate.begin(HEAD_UP) && !f.gate.begin(FLAT));
        f.advance(320);
        check(f.writes == 1 && f.gate.complete(true));
        f.advance(80);
        check(f.writes == 2);
        f.gate.release();
        check(!f.gate.begin(LEG_DOWN) && f.gate.complete(true));
        f.advance(2000);
        check(f.writes == 2 && f.events.isEmpty());
        check(f.gate.begin(LEG_DOWN));
        f.advance(2000);
        check(f.writes == 3 && f.faults == 1 && f.events.isEmpty());
        check(f.gate.begin(LEG_UP));
        f.gate.reset();
        f.advance(2000);
        check(f.writes == 4 && f.events.isEmpty());
        f.accept = false;
        check(!f.gate.begin(HEAD_DOWN) && f.faults == 2 && f.events.isEmpty());
        f = new Fake();
        check(f.gate.begin(HEAD_DOWN));
        for (int i = 0; i < 150; i++) {
            check(f.gate.complete(true));
            f.advance(100);
        }
        check(f.writes == 150 && f.limits == 1 && f.events.isEmpty());
        check(f.gate.begin(FLAT));
        check(!f.gate.complete(false) && f.faults == 1 && f.events.isEmpty());
        check(f.gate.begin(QUERY) && f.gate.complete(true));
        f.advance(2000);
        check(f.writes == 152 && f.events.isEmpty());
    }
}
