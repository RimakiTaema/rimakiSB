package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.config.SoundSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioFiltersTest {
    @Test
    void disabledFiltersReturnAnUnchangedCopy() {
        short[] pcm = {0, 100, -200, 300};
        short[] result = AudioFilters.apply(pcm, new SoundSettings());
        assertArrayEquals(pcm, result);
        assertNotSame(pcm, result);
    }

    @Test
    void enabledEffectsChangeAudioAndPitchChangesDuration() {
        short[] pcm = new short[32000];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (Math.sin(i * .1) * 12000);

        SoundSettings echo = new SoundSettings();
        echo.echo = true;
        assertFalse(java.util.Arrays.equals(pcm, AudioFilters.apply(pcm, echo)));

        SoundSettings pitch = new SoundSettings();
        pitch.pitch = true;
        assertTrue(AudioFilters.apply(pcm, pitch).length < pcm.length);

        SoundSettings distortion = new SoundSettings();
        distortion.distortion = true;
        assertFalse(java.util.Arrays.equals(pcm, AudioFilters.apply(pcm, distortion)));
    }

    @Test
    void resampleSpeedScalesLengthAndPreservesIdentityAtOneX() {
        short[] pcm = new short[1000];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (i - 500);
        assertSame(pcm, AudioFilters.resampleSpeed(pcm, 1.0));
        assertEquals(500, AudioFilters.resampleSpeed(pcm, 2.0).length);
        assertEquals(2000, AudioFilters.resampleSpeed(pcm, 0.5).length);
    }
}
