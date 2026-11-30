package io.mo.mnblocker;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import android.system.Os;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class DetectedChannelsStoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void burstAndPrunePersistTheLatestRecordsForEachUser() throws Exception {
        File file = new File(tmp.getRoot(), "detected_channels.json");
        ScheduledExecutorService writer = mock(ScheduledExecutorService.class);
        DetectedChannelsStore store = new DetectedChannelsStore(file, writer);
        ArgumentCaptor<Runnable> flush = ArgumentCaptor.forClass(Runnable.class);
        try (MockedStatic<Os> os = mockStatic(Os.class)) {
            // Supply the Android rename syscall on the host JVM.
            os.when(() -> Os.rename(anyString(), anyString())).thenAnswer(call -> {
                Files.move(Paths.get(call.getArgument(0, String.class)),
                        Paths.get(call.getArgument(1, String.class)), StandardCopyOption.ATOMIC_MOVE);
                return null;
            });
            store.record(channel(0, "first", "old"));
            store.record(channel(0, "second", "old"));
            store.record(channel(0, "unchanged", "same values"));
            store.record(channel(10, "first", "other profile"));
            verify(writer).schedule(flush.capture(), eq(500L), eq(TimeUnit.MILLISECONDS));
            assertFalse(file.exists());
            flush.getValue().run();

            // Restart, then refresh one record while its earlier package lookup is in flight.
            store = new DetectedChannelsStore(file, writer);
            List<ChannelRecord> missing = new ArrayList<>();
            for (ChannelRecord r : store.snapshot()) {
                if (r.userId == 0) missing.add(r);
            }
            assertEquals(3, missing.size());
            store.record(channel(0, "second", "observed again"));
            store.record(channel(0, "unchanged", "same values"));
            store.removeMissing(missing);
            verify(writer, times(2)).schedule(flush.capture(), eq(500L), eq(TimeUnit.MILLISECONDS));
            flush.getValue().run();

            List<ChannelRecord> saved = new ArrayList<>(new DetectedChannelsStore(file, writer).snapshot());
            assertEquals(3, saved.size());
            assertEquals("unchanged", saved.get(0).id);
            assertEquals(10, saved.get(1).userId);
            assertEquals("observed again", saved.get(2).name);
        }
    }

    private static ChannelRecord channel(int userId, String id, String name) {
        return new ChannelRecord("example.pkg", userId, id, name, "", 3, false, 1L);
    }
}
