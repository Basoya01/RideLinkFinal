package com.ridelink.di

import androidx.lifecycle.ViewModel
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.inject.Provider

class DaggerViewModelFactoryTest {

    private class SampleViewModel : ViewModel()
    private class UnboundViewModel : ViewModel()

    @Test
    fun createsFreshViewModelInstancesFromMultibindingMap() {
        val factory = DaggerViewModelFactory(
            providers = mapOf(
                SampleViewModel::class.java to Provider<ViewModel> { SampleViewModel() }
            )
        )

        val first = factory.create(SampleViewModel::class.java)
        val second = factory.create(SampleViewModel::class.java)
        assertTrue(first is SampleViewModel)
        assertNotSame(first, second)
    }

    @Test(expected = IllegalArgumentException::class)
    fun throwsClearErrorWhenViewModelBindingIsMissing() {
        val factory = DaggerViewModelFactory(emptyMap())
        factory.create(UnboundViewModel::class.java)
    }
}
