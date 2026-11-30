package com.downloader.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.SchedulingConfig
import com.downloader.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val destination: Destination = Destination.ByFileType,
    val scheduling: SchedulingConfig = SchedulingConfig(),
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {

    val state: StateFlow<SettingsUiState> = combine(settings.destination, settings.schedulingConfig, ::SettingsUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    private val _errors = Channel<String>(Channel.BUFFERED)
    val errors: Flow<String> = _errors.receiveAsFlow()

    fun setDestination(destination: Destination) = viewModelScope.launch {
        try {
            settings.setDestination(destination)
        } catch (e: SecurityException) {
            _errors.send("Couldn't get access to that folder")
        }
    }

    fun setMaxConcurrent(value: Int) = viewModelScope.launch { settings.setMaxConcurrent(value) }
    fun setWifiOnly(value: Boolean) = viewModelScope.launch { settings.setWifiOnly(value) }
    fun setWaitWhileBatteryLow(value: Boolean) = viewModelScope.launch { settings.setWaitWhileBatteryLow(value) }
}
