package io.mo.mnblocker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class HookAliveStoreTest {
    private static final long BOOT = 1_000_000;

    @Test
    public void currentBeaconCarriesTheHooksEffectiveState() {
        String header = BOOT + "\n" + BuildConfig.VERSION_NAME + "\n";
        HookAliveStore.Snapshot running = HookAliveStore.parse(header + "safe_mode=0\n", BOOT);
        assertEquals(HookAliveStore.State.ALIVE, running.state);
        assertEquals(Boolean.FALSE, running.safeMode);
        assertEquals(Boolean.TRUE, HookAliveStore.parse(header + "safe_mode=1", BOOT).safeMode);
    }

    @Test
    public void obsoleteOrUnreadableReportsUseTheFlagFallback() {
        HookAliveStore.Snapshot stale = HookAliveStore.parse("100\nold\nsafe_mode=1", BOOT);
        assertEquals(HookAliveStore.State.NOT_LOADED, stale.state);
        assertNull(stale.safeMode);
        assertNull(HookAliveStore.parse((BOOT - 1000) + "\nold\nsafe_mode=1", BOOT).safeMode);
        HookAliveStore.Snapshot legacy = HookAliveStore.parse(BOOT + "\nold", BOOT);
        assertEquals(HookAliveStore.State.VERSION_MISMATCH, legacy.state);
        assertNull(legacy.safeMode);
        assertNull(HookAliveStore.parse(BOOT + "\nold\nsafe_mode=10", BOOT).safeMode);
        assertNull(HookAliveStore.parse("invalid", BOOT).safeMode);
    }

    @Test
    public void flagProbeRequiresPositiveShellOutput() {
        assertFalse(new ShellUtils.ShellResult(0, "", "").confirms("PRESENT"));
        assertFalse(new ShellUtils.ShellResult(0, "NOT_PRESENT", "").confirms("PRESENT"));
        assertFalse(new ShellUtils.ShellResult(1, "PRESENT", "").confirms("PRESENT"));
        assertTrue(new ShellUtils.ShellResult(0, "PRESENT\n", "").confirms("PRESENT"));
    }
}
