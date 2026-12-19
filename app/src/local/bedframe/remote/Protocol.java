package local.bedframe.remote;

import java.nio.charset.StandardCharsets;

public final class Protocol {
    private Protocol() {}

    public enum Command {
        QUERY("Q"), HEAD_UP("a"), HEAD_DOWN("b"), LEG_UP("c"), LEG_DOWN("d"),
        FLAT("e"), LIGHT("G"), VOICE("M"), AUTO_SNORE("rL"),
        ZERO_G("lL"), MOVIE("jL"), SLEEP("oL"), SNORE("iL"),
        CIRCULATION("nL"), YOGA("kL"), MATERNITY("mL"), ASSIST("qL"),
        PLAY("w3"), PREV("w6"), NEXT("w7"), SOURCE("w8"), QUIETER("w2"), LOUDER("w1");

        public final String code;
        Command(String code) { this.code = code; }
        public byte[] encode() { return ("BLE," + code).getBytes(StandardCharsets.US_ASCII); }
        public boolean direction() {
            return this == HEAD_UP || this == HEAD_DOWN || this == LEG_UP || this == LEG_DOWN;
        }
    }

    private static int u(byte b) { return b & 255; }
    private static boolean bit(byte b, int n) { return (b & (1 << n)) != 0; }

    public static final class Position {
        public final int headRaw, legRaw;
        private Position(byte[] b) {
            headRaw = u(b[1]) | u(b[2]) << 8;
            legRaw = u(b[3]) | u(b[4]) << 8;
        }
    }

    public static Position decodeA8(byte[] b) {
        return b != null && b.length == 5 && u(b[0]) == 0xa8 ? new Position(b) : null;
    }

    public enum Probe { READING, OPEN, SHORT, UNCONFIGURED }

    public static final class Heating {
        public final boolean enabled, halfHour;
        public final int setTemperature, probeRaw, timerHours, addHeatingHours, addHeatingMinutes;
        public final Probe probe;
        private Heating(byte[] b, int side) {
            enabled = bit(b[4], 6 + side);
            halfHour = bit(b[8], 4 * side);
            setTemperature = u(b[9 + side]);
            probeRaw = u(b[11 + side]);
            switch (probeRaw) {
                case 201: probe = Probe.OPEN; break;
                case 202: probe = Probe.SHORT; break;
                case 203: probe = Probe.UNCONFIGURED; break;
                default: probe = Probe.READING;
            }
            // Expose the option bits separately. They are not a reliable remaining time.
            timerHours = (u(b[16]) >> (4 * side)) & 15;
            addHeatingHours = (u(b[17]) >> (4 * side)) & 15;
            addHeatingMinutes = u(b[18 + side]);
        }
    }

    public static final class Status {
        public final boolean lyingFlat, wakeTimer, voice, rightFlat, heartLeft, heartRight;
        public final boolean circulation, zeroG, sleep, autoSnore, rightCirculation, rightZeroG, rightSleep;
        public final boolean maternity, movie, rightMaternity, rightMovie, wifi;
        public final boolean light, snore, rightSnore, yoga, rightYoga;
        public final boolean customL, customR, customLL, customRR;
        public final boolean playing, bluetoothMusic, assist;
        public final int volume;
        public final Heating leftHeat, rightHeat;
        private final byte[] raw;

        private Status(byte[] b) {
            raw = b.clone(); // Includes unknown bits and bytes 13–15.
            lyingFlat = bit(b[1], 0);
            wakeTimer = bit(b[1], 1);
            voice = bit(b[1], 3);
            rightFlat = bit(b[1], 4);
            heartLeft = bit(b[1], 6);
            heartRight = bit(b[1], 7);
            circulation = bit(b[2], 0);
            zeroG = bit(b[2], 1);
            sleep = bit(b[2], 2);
            autoSnore = bit(b[2], 3);
            rightCirculation = bit(b[2], 4);
            rightZeroG = bit(b[2], 5);
            rightSleep = bit(b[2], 6);
            maternity = bit(b[3], 0);
            movie = bit(b[3], 1);
            rightMaternity = bit(b[3], 4);
            rightMovie = bit(b[3], 5);
            wifi = bit(b[3], 7);
            light = bit(b[5], 0);
            snore = bit(b[5], 1);
            rightSnore = bit(b[5], 2);
            yoga = bit(b[5], 3);
            rightYoga = bit(b[5], 7);
            customL = bit(b[6], 4);
            customR = bit(b[6], 5);
            customLL = bit(b[6], 6);
            customRR = bit(b[6], 7);
            volume = b[7] & 7;
            playing = bit(b[7], 3);
            bluetoothMusic = bit(b[7], 5);
            assist = bit(b[7], 6);
            leftHeat = new Heating(b, 0);
            rightHeat = new Heating(b, 1);
        }

        public int raw(int index) { return u(raw[index]); }
    }

    public static Status decodeA1(byte[] b) {
        return b != null && b.length == 20 && u(b[0]) == 0xa1 ? new Status(b) : null;
    }
}
