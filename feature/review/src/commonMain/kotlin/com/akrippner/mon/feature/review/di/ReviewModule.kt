package com.akrippner.mon.feature.review.di

import com.akrippner.mon.feature.review.ReviewViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val reviewModule = module { viewModel { ReviewViewModel(get(), get(), get()) } }
