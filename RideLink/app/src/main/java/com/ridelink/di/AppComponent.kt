package com.ridelink.di

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import com.ridelink.MainActivity
import com.ridelink.data.mirroring.ProjectionCaptureService
import dagger.BindsInstance
import dagger.Component
import javax.inject.Singleton

@Singleton
@Component(
    modules = [
        CoreModule::class,
        NetworkNavigationModule::class,
        MirroringModule::class,
        ViewModelModule::class
    ]
)
interface AppComponent {

    val viewModelFactory: ViewModelProvider.Factory

    fun inject(activity: MainActivity)
    fun inject(service: ProjectionCaptureService)

    @Component.Factory
    interface Factory {
        fun create(@BindsInstance application: Application): AppComponent
    }
}
