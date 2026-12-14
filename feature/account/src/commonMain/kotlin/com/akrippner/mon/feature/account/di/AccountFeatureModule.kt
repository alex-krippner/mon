package com.akrippner.mon.feature.account.di

import com.akrippner.mon.feature.account.AccountViewModel
import com.akrippner.mon.feature.account.devSignInEnabled
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val accountFeatureModule = module { viewModel { AccountViewModel(get(), devSignInEnabled()) } }
