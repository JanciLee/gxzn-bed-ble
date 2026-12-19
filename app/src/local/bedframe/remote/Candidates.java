package local.bedframe.remote;

import java.util.*;

/** Merge separate advertisements and scan responses by address, never by name. */
final class Candidates {
    static final class Entry {
        final String address, name;
        final int rssi;
        final boolean advertised;
        Entry(String address, String name, int rssi, boolean advertised) {
            this.address = address;
            this.name = name;
            this.rssi = rssi;
            this.advertised = advertised;
        }

        String label() { return name.isEmpty() ? "未命名设备" : name; }
    }

    private final Map<String, Entry> seen = new HashMap<>();

    void clear() { seen.clear(); }

    Entry update(String address, String name, int rssi, boolean advertised) {
        Entry previous = seen.get(address);
        name = name == null ? "" : name.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
        if (previous != null) {
            advertised |= previous.advertised;
            if (name.isEmpty()) name = previous.name;
        }
        Entry entry = new Entry(address, name, rssi, advertised);
        seen.put(address, entry);
        return entry;
    }

    List<Entry> visible() {
        List<Entry> rows = new ArrayList<>();
        for (Entry entry : seen.values()) {
            if (entry.advertised || !entry.name.isEmpty() || (entry.rssi >= -75 && entry.rssi < 0))
                rows.add(entry);
        }
        rows.sort(Comparator.comparing((Entry e) -> !e.advertised)
                .thenComparingInt(e -> -e.rssi).thenComparing(e -> e.address));
        return rows;
    }
}
