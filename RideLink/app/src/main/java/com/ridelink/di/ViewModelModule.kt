package com.ridelink.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ridelink.presentation.presenter.PresenterViewModel
import com.ridelink.presentation.viewer.ViewerViewModel
import dagger.Binds
import dagger.Module
import dagger.multibindings.IntoMap
import javax.inject.Singleton

@Module
abstract class ViewModelModule {

    @Binds
    @IntoMap
    @ViewModelKey(PresenterViewModel::class)
    abstract fun bindPresenterViewModel(viewModel: PresenterViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(ViewerViewModel::class)
    abstract fun bindViewerViewModel(viewModel: ViewerViewModel): ViewModel

    @Binds
    @Singleton
    abstract fun bindViewModelFactory(factory: DaggerViewModelFactory): ViewModelProvider.Factory
}
