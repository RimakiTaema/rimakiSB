package net.rimaki.rimakisb.voice;

public interface VoiceBridge {
    boolean isAvailable();
    boolean isConnected();
    boolean isMuted();
    void submitPcm(short[] frame, float soundVolume);
    void stop();
    String getBackendName();
}
