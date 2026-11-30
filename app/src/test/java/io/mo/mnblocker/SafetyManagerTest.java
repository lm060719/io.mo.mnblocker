package io.mo.mnblocker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

public final class SafetyManagerTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File tripFlag() {
        return new File(tmp.getRoot(), SafetyManager.FLAG_FILE_NAME);
    }

    private File disableFlag() {
        return new File(tmp.getRoot(), SafetyManager.DISABLE_FLAG_FILE_NAME);
    }

    @Test
    public void reportsDeferredStartupThenClearAndRuntimeTrip() throws Exception {
        assertTrue(tripFlag().createNewFile());
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        try (MockedStatic<HookAliveStore> beacon = mockStatic(HookAliveStore.class)) {
            safety.startReportingToApp();
            beacon.verify(() -> HookAliveStore.mark(true));
            assertTrue(tripFlag().delete());
            safety.syncFromDisk();
            beacon.verify(() -> HookAliveStore.mark(false));
            for (int i = 0; i < 3; i++) safety.onSystemUiDied("handleAppDiedLocked");
            beacon.verify(() -> HookAliveStore.mark(true), times(2));
        }
    }

    @Test
    public void defaultProtectionTripsOnThirdDeathAndSurvivesRestart() throws Exception {
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        assertTrue(safety.hookingAllowed());
        safety.onSystemUiDied("appDiedLocked");
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.hookingAllowed());
        safety.onSystemUiDied("appDiedLocked");
        assertFalse(safety.hookingAllowed());
        assertTrue(tripFlag().exists());
        assertTrue(new String(Files.readAllBytes(tripFlag().toPath()), StandardCharsets.UTF_8)
                .contains("process=com.android.systemui | observed_by=ActivityManagerService#appDiedLocked"));
        assertTrue(new SafetyManager(tmp.getRoot()).isSafeMode());
    }

    @Test
    public void disabledProtectionBypassesExistingTripAtStartup() throws Exception {
        assertTrue(tripFlag().createNewFile());
        assertTrue(disableFlag().createNewFile());
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        assertTrue(safety.hookingAllowed());
        assertFalse(safety.isSafeMode());
        assertFalse(safety.syncFromDisk());
    }

    @Test
    public void disabledProtectionDoesNotTripAfterRepeatedDeathsOrRestart() throws Exception {
        assertTrue(disableFlag().createNewFile());
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        for (int i = 0; i < 10; i++) {
            safety.onSystemUiDied("appDiedLocked");
        }
        assertTrue(safety.hookingAllowed());
        assertFalse(tripFlag().exists());
        assertTrue(new SafetyManager(tmp.getRoot()).hookingAllowed());
    }

    @Test
    public void runtimeDisableImmediatelyResumesTrippedHooks() throws Exception {
        assertTrue(tripFlag().createNewFile());
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        assertFalse(safety.hookingAllowed());
        assertTrue(disableFlag().createNewFile());
        assertFalse(safety.syncFromDisk());
        assertTrue(safety.hookingAllowed());
        // The UI clears the old trip while the override is active.
        assertTrue(tripFlag().delete());
        assertTrue(disableFlag().delete());
        assertFalse(safety.syncFromDisk());
        safety.onSystemUiDied("appDiedLocked");
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.hookingAllowed());
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.isSafeMode());
    }

    @Test
    public void togglingProtectionResetsCrashWindowEvenBeforeObserverRuns() throws Exception {
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        safety.onSystemUiDied("appDiedLocked");
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(disableFlag().createNewFile());
        safety.onSystemUiDied("appDiedLocked");
        assertFalse(tripFlag().exists());
        for (int i = 0; i < 5; i++) {
            safety.onSystemUiDied("appDiedLocked");
        }
        assertTrue(disableFlag().delete());
        safety.onSystemUiDied("appDiedLocked");
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.hookingAllowed());
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.isSafeMode());
    }

    @Test
    public void clearingTripStartsFreshCrashWindow() {
        SafetyManager safety = new SafetyManager(tmp.getRoot());
        for (int i = 0; i < 3; i++) {
            safety.onSystemUiDied("appDiedLocked");
        }
        assertTrue(tripFlag().delete());
        assertFalse(safety.syncFromDisk());
        safety.onSystemUiDied("appDiedLocked");
        assertTrue(safety.hookingAllowed());
    }
}
