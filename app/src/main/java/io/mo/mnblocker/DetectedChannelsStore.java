package io.mo.mnblocker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The list of notification channels the hook has seen.
 *
 * Direction: hook (system_server) -> app UI.
 *
 * The hook updates its in-memory map immediately and batches disk writes.
 * The app reads the most recently published snapshot.
 *
 * File: /data/system/mnblocker/detected_channels.json
 * It is made world-readable so the module app (a different uid) can read it.
 * NOTE: on a few strict SELinux ROMs a foreign uid may still be denied; the UI
 * degrades gracefully and just shows an empty list with a hint in that case.
 */
final class DetectedChannelsStore {

    private static final String FILE = HookLogger.DIR + "/detected_channels.json";
    /** Hard cap so a misbehaving device cannot grow the file without bound. */
    private static final int MAX_ENTRIES = 1000;
    private static final long FLUSH_DELAY_MS = 500;

    // ---- hook-side live state ----
    private final LinkedHashMap<String, ChannelRecord> live = new LinkedHashMap<>();
    private final File file;
    private final ScheduledExecutorService writer;
    private boolean flushPending;
    private boolean loadedFromDisk;

    DetectedChannelsStore() {
        this(new File(FILE), Executors.newSingleThreadScheduledExecutor(
                r -> new Thread(r, "MNBlocker-channel-writer")));
    }

    DetectedChannelsStore(File file, ScheduledExecutorService writer) {
        this.file = file;
        this.writer = writer;
    }

    /**
     * Record (insert or update) a channel and persist. Called from the hook.
     * Synchronised: system_server may invoke channel APIs from several threads.
     */
    synchronized void record(ChannelRecord r) {
        ensureLoaded();
        String key = r.key();
        ChannelRecord prev = live.get(key);
        if (prev != null && prev.importance == r.importance && prev.regexMatched == r.regexMatched
                && prev.name.equals(r.name) && prev.desc.equals(r.desc)) {
            // A lookup which started before this observation must not prune it.
            live.put(key, r);
            return;
        }

        // Re-insert at the end so most-recently-seen sorts last by insertion.
        live.remove(key);
        live.put(key, r);

        // Trim oldest if we somehow exceed the cap.
        while (live.size() > MAX_ENTRIES) {
            String oldest = live.keySet().iterator().next();
            live.remove(oldest);
        }

        scheduleFlush(FLUSH_DELAY_MS);
    }

    /** Only prune records from the lookup snapshot, preserving newer observations. */
    synchronized void removeMissing(List<ChannelRecord> records) {
        boolean changed = false;
        for (ChannelRecord r : records) {
            if (live.remove(r.key(), r)) changed = true;
        }
        if (changed) scheduleFlush(FLUSH_DELAY_MS);
    }

    // Caller holds the store lock. The first change sets the deadline even in a sustained burst.
    private void scheduleFlush(long delayMs) {
        if (flushPending) return;
        flushPending = true;
        writer.schedule(this::flush, delayMs, TimeUnit.MILLISECONDS);
    }

    private void flush() {
        List<ChannelRecord> records;
        synchronized (this) {
            records = new ArrayList<>(live.values());
            flushPending = false;
        }
        try {
            JSONArray arr = new JSONArray();
            for (ChannelRecord r : records) {
                arr.put(r.toJson());
            }
            HookSnapshotFile.write(file, arr.toString());
        } catch (Throwable t) {
            HookLogger.e("Failed to persist detected channels", t);
            synchronized (this) {
                scheduleFlush(30_000);
            }
        }
    }

    /**
     * App UI variant: direct read first; if SELinux denies it, fall back to su cat.
     *
     * "Read succeeded but there is nothing here" and "could not read" must stay
     * distinguishable. Falling back on an empty LIST conflated the two, so a
     * fresh install — where the hook has legitimately recorded no channels yet —
     * spawned su on every call, on the main thread, only to be handed back the
     * same empty list.
     */
    static List<ChannelRecord> readAllFromDiskForApp() {
        String normal = readNormal(FILE);
        if (normal != null) {
            return parse(normal);
        }
        if (ShellUtils.missIsConclusive(FILE)) {
            return new ArrayList<>(); // directory visible, file absent => no data yet
        }
        return parse(ShellUtils.suReadFile(FILE));
    }

    private static String readNormal(String path) {
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(path),
                StandardCharsets.UTF_8)) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[4096];
            int n;
            while ((n = reader.read(buffer)) != -1) text.append(buffer, 0, n);
            return text.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static List<ChannelRecord> parse(String json) {
        List<ChannelRecord> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    out.add(ChannelRecord.fromJson(o));
                }
            }
        } catch (Throwable t) {
            // app side has no HookLogger file access guarantee; swallow quietly
        }
        return out;
    }

    /** Hook-side snapshot, for logging/debugging. */
    synchronized Collection<ChannelRecord> snapshot() {
        ensureLoaded();
        return new ArrayList<>(live.values());
    }

    private void ensureLoaded() {
        if (loadedFromDisk) return;
        for (ChannelRecord prev : parse(readNormal(file.getPath()))) live.put(prev.key(), prev);
        loadedFromDisk = true;
    }
}
