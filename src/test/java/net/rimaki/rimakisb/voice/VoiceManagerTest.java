package net.rimaki.rimakisb.voice;

import net.rimaki.rimakisb.config.RimakiConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class VoiceManagerTest {

    private static final class FakeBridge implements VoiceBridge {
        private final String name;
        FakeBridge(String name) { this.name = name; }
        @Override public boolean isAvailable() { return true; }
        @Override public boolean isConnected() { return false; }
        @Override public boolean isMuted() { return false; }
        @Override public void submitPcm(short[] frame, float soundVolume) {}
        @Override public void stop() {}
        @Override public String getBackendName() { return name; }
    }

    private final FakeBridge svc = new FakeBridge("svc");
    private final FakeBridge pv = new FakeBridge("pv");

    @Test
    void autoPrefersSimpleVoiceChat() {
        assertSame(svc, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.AUTO,
                true, true, svc,
                true, true, pv));
    }

    @Test
    void autoFallsBackToPlasmoWhenSvcApiUnusable() {
        assertSame(pv, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.AUTO,
                true, false, svc,
                true, true, pv));
    }

    @Test
    void autoFallsBackToPlasmoWhenSvcAbsent() {
        assertSame(pv, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.AUTO,
                false, false, null,
                true, true, pv));
    }

    @Test
    void autoSelectsSvcWhenOnlySvcPresent() {
        assertSame(svc, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.AUTO,
                true, true, svc,
                false, false, null));
    }

    @Test
    void autoSelectsNothingWhenNeitherModPresent() {
        assertNull(VoiceManager.selectBridge(RimakiConfig.VoiceBackend.AUTO,
                false, false, null,
                false, false, null));
    }

    @Test
    void explicitSvcIgnoresPlasmoAndUsability() {
        assertSame(svc, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.SIMPLE_VOICE_CHAT,
                true, false, svc,
                true, true, pv));
    }

    @Test
    void explicitPlasmoIgnoresSvc() {
        assertSame(pv, VoiceManager.selectBridge(RimakiConfig.VoiceBackend.PLASMO_VOICE,
                true, true, svc,
                true, false, pv));
    }

    @Test
    void explicitBackendWithoutModSelectsNothing() {
        assertNull(VoiceManager.selectBridge(RimakiConfig.VoiceBackend.SIMPLE_VOICE_CHAT,
                false, false, null,
                true, true, pv));
        assertNull(VoiceManager.selectBridge(RimakiConfig.VoiceBackend.PLASMO_VOICE,
                true, true, svc,
                false, false, null));
    }
}
