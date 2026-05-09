/**
 * @file ExampleInstrumentedTest.kt
 * @brief Android instrumentation smoke test for the app module.
 */
package com.masterrebatebank.wallet

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4

import org.junit.Test
import org.junit.runner.RunWith

import org.junit.Assert.*

/**
 * @brief Example instrumented test executed on an Android device.
 */
@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
    /**
     * @brief Verify the app context exposes the expected package name.
     */
    @Test
    fun useAppContext() {
        // Context of the app under test.
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.masterrebatebank.wallet", appContext.packageName)
    }
}
