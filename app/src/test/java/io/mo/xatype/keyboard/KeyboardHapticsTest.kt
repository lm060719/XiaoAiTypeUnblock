package io.mo.xatype.keyboard

import io.mo.xatype.config.ConfigManager
import io.mo.xatype.config.ConfigSchema
import io.mo.xatype.keyboard.KeyboardHaptics.Mode
import org.junit.Assert.*
import org.junit.Test

class KeyboardHapticsTest {
    @Test fun nativeLimitIsTheDefaultAndTheSettingIsGlobal() {
        assertEquals(false, ConfigSchema.defaults[ConfigManager.KEY_NATIVE_VIBRATION_LIMIT])
        assertEquals(ConfigSchema.Scope.GLOBAL, ConfigSchema[ConfigManager.KEY_NATIVE_VIBRATION_LIMIT]!!.scope)
    }

    @Test fun existingNativeLimitMigratesOnlyWhenNoModeHasBeenSelected() {
        assertEquals(Mode.OFF, Mode.resolve(null, false))
        assertEquals(Mode.NATIVE_200, Mode.resolve(null, true))
        assertEquals(Mode.OFF, Mode.resolve(Mode.OFF.name, true))
        assertEquals(Mode.ONE_SHOT, Mode.resolve(Mode.ONE_SHOT.name, true))
        assertEquals(Mode.NATIVE_200, Mode.resolve(Mode.NATIVE_200.name, false))
    }

    @Test fun oneShotUsesTheReferenceDefaultsAndClampsSavedValues() {
        val amplitude = checkNotNull(ConfigSchema[ConfigManager.KEY_HAPTIC_AMPLITUDE])
        val duration = checkNotNull(ConfigSchema[ConfigManager.KEY_HAPTIC_DURATION])
        assertEquals(255, amplitude.default)
        assertEquals(22, duration.default)
        assertEquals(0, amplitude.normalize(-1))
        assertEquals(255, amplitude.normalize(256))
        assertEquals(5, duration.normalize(4))
        assertEquals(60, duration.normalize(61))
    }

    @Test fun originalSliderValuesIncludingZeroKeepTheirMeaning() {
        for (value in 0..100) {
            assertEquals(value, KeyboardHaptics.intensity(value, false))
            assertEquals(value, KeyboardHaptics.intensity(value, true))
        }
    }

    @Test fun extendedValuesArePreservedWithoutMultiplyingTheOriginalRange() {
        assertEquals(150, KeyboardHaptics.intensity(150, true))
        assertEquals(200, KeyboardHaptics.intensity(200, true))
        assertEquals(200, KeyboardHaptics.intensity(Int.MAX_VALUE, true))
        assertEquals(0, KeyboardHaptics.intensity(Int.MIN_VALUE, true))
    }

    @Test fun disablingTheFeatureCapsPreviouslySavedHighValuesAtTheNativeMaximum() {
        assertEquals(100, KeyboardHaptics.intensity(150, false))
        assertEquals(100, KeyboardHaptics.intensity(200, false))
        assertEquals(100, KeyboardHaptics.intensity(Int.MAX_VALUE, false))
    }
}
