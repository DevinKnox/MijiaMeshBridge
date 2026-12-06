package dev.devinknox.mijiameshbridge.voice.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.devinknox.mijiameshbridge.voice.VoiceConfigStore
import dev.devinknox.mijiameshbridge.voice.data.VoiceRepository
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfigCodec
import dev.devinknox.mijiameshbridge.voice.model.VoiceCommandRule
import dev.devinknox.mijiameshbridge.voice.model.VoiceFilterConfig
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

class VoiceViewModel(
    private val repository: VoiceRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    private val vadSaveRequests = Channel<VadPreset>(capacity = Channel.CONFLATED)

    init {
        viewModelScope.launch {
            repository.observeVadConfig().collect { cfg ->
                _uiState.update {
                    it.copy(
                        vadEnabled = cfg.enabled,
                        vadTailMs = cfg.tailMs,
                        vadHeadMs = cfg.headMs
                    )
                }
            }
        }

        viewModelScope.launch {
            repository.observeVoiceConfig().collect { snap ->
                _uiState.update { state ->
                    val sim = if (state.testQuery.isNotBlank()) {
                        repository.simulateQuery(state.testQuery, snap.config)
                    } else {
                        null
                    }
                    state.copy(
                        config = snap.config,
                        configVersion = snap.version,
                        isCustomized = snap.isCustomized,
                        simulationResult = sim
                    )
                }
            }
        }

        viewModelScope.launch {
            vadSaveRequests.receiveAsFlow().collect { preset ->
                repository.saveVadConfig(preset.enabled, preset.tailMs)
                val feedback = if (preset.enabled) {
                    val sec = String.format(Locale.US, "%.1f", preset.tailMs / 1000.0)
                    "已设置小爱尾静音停顿：${sec} 秒（下次语音唤醒生效，免重启小爱）"
                } else {
                    "已关闭慢语速 VAD 延长，恢复小爱默认判定（下次语音唤醒生效）"
                }
                _uiState.update {
                    it.copy(isError = false, feedbackMessage = feedback)
                }
            }
        }
    }

    fun selectVadPreset(preset: VadPreset) {
        vadSaveRequests.trySend(preset)
    }

    fun selectFilter(filter: VoiceRuleFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onTestQueryChange(query: String) {
        _uiState.update { state ->
            val sim = if (query.isNotBlank()) {
                repository.simulateQuery(query, state.config)
            } else {
                null
            }
            state.copy(testQuery = query, simulationResult = sim)
        }
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean) {
        val current = _uiState.value.config
        val updatedRules = current.rules.map {
            if (it.id == ruleId) it.copy(enabled = enabled) else it
        }
        persistConfig(
            newConfig = current.copy(rules = updatedRules),
            successMsg = if (enabled) "已启用指令，下次唤醒生效" else "已停用指令，下次唤醒生效"
        )
    }

    fun upsertRule(rule: VoiceCommandRule) {
        val current = _uiState.value.config
        val exists = current.rules.any { it.id == rule.id }
        val updatedRules = if (exists) {
            current.rules.map { if (it.id == rule.id) rule else it }
        } else {
            listOf(rule) + current.rules
        }
        persistConfig(
            newConfig = current.copy(rules = updatedRules),
            successMsg = if (exists) "已更新指令「${rule.name}」" else "已新增指令「${rule.name}」"
        )
    }

    fun deleteRule(ruleId: String) {
        val current = _uiState.value.config
        val target = current.rules.firstOrNull { it.id == ruleId } ?: return
        if (target.builtin) {
            _uiState.update {
                it.copy(isError = true, feedbackMessage = "内置指令不可删除，可关闭开关或重置为默认")
            }
            return
        }
        val updatedRules = current.rules.filterNot { it.id == ruleId }
        persistConfig(
            newConfig = current.copy(rules = updatedRules),
            successMsg = "已删除自定义指令「${target.name}」"
        )
    }

    fun resetSingleBuiltinRule(ruleId: String) {
        val defaultRule = VoiceConfigStore.loadDefaultConfig().rules.firstOrNull { it.id == ruleId } ?: return
        val current = _uiState.value.config
        val updatedRules = current.rules.map { if (it.id == ruleId) defaultRule else it }
        persistConfig(
            newConfig = current.copy(rules = updatedRules),
            successMsg = "已将「${defaultRule.name}」恢复为默认配置"
        )
    }

    fun updateFiltersAndDeviceLabel(deviceLabel: String, filters: VoiceFilterConfig) {
        val current = _uiState.value.config
        val normalizedLabel = deviceLabel.trim().ifEmpty { current.deviceLabel }
        persistConfig(
            newConfig = current.copy(deviceLabel = normalizedLabel, filters = filters),
            successMsg = "已保存设备称呼与触发/屏蔽词表"
        )
    }

    fun currentRawJson(): String {
        return VoiceCommandConfigCodec.toJsonString(_uiState.value.config, indentSpaces = 2)
    }

    fun saveRawJson(rawJson: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val res = repository.saveRawJson(rawJson)
            if (res.isSuccess) {
                val (cfg, ver) = res.getOrThrow()
                _uiState.update {
                    it.copy(
                        isError = false,
                        feedbackMessage = "已保存原始 JSON（规则 ${cfg.rules.size} 条，版本 v$ver）"
                    )
                }
                onSuccess()
            } else {
                _uiState.update {
                    it.copy(
                        isError = true,
                        feedbackMessage = "JSON 保存失败：${res.exceptionOrNull()?.message ?: "格式错误"}"
                    )
                }
            }
        }
    }

    fun resetAllToDefault() {
        viewModelScope.launch {
            val ver = repository.resetToDefault()
            _uiState.update {
                it.copy(
                    isError = false,
                    feedbackMessage = "已恢复默认指令配置文件（版本 v$ver）"
                )
            }
        }
    }

    fun exportConfigToUri(uri: Uri) {
        viewModelScope.launch {
            val res = repository.exportToUri(uri)
            _uiState.update {
                if (res.isSuccess) {
                    it.copy(isError = false, feedbackMessage = "已导出指令配置文件 (.json)")
                } else {
                    it.copy(
                        isError = true,
                        feedbackMessage = "导出失败：${res.exceptionOrNull()?.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun importConfigFromUri(uri: Uri) {
        viewModelScope.launch {
            val res = repository.importFromUri(uri)
            _uiState.update {
                if (res.isSuccess) {
                    val (cfg, ver) = res.getOrThrow()
                    it.copy(
                        isError = false,
                        feedbackMessage = "已导入配置（共 ${cfg.rules.size} 条规则，版本 v$ver）"
                    )
                } else {
                    it.copy(
                        isError = true,
                        feedbackMessage = "导入失败：${res.exceptionOrNull()?.message ?: "文件无效"}"
                    )
                }
            }
        }
    }

    private fun persistConfig(
        newConfig: dev.devinknox.mijiameshbridge.voice.model.VoiceCommandConfig,
        successMsg: String
    ) {
        viewModelScope.launch {
            val res = repository.saveVoiceConfig(newConfig)
            _uiState.update {
                if (res.isSuccess) {
                    it.copy(
                        isError = false,
                        feedbackMessage = "$successMsg（已同步，免重启小爱）"
                    )
                } else {
                    it.copy(
                        isError = true,
                        feedbackMessage = "保存失败：${res.exceptionOrNull()?.message ?: "校验未通过"}"
                    )
                }
            }
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return VoiceViewModel(VoiceRepository(appContext)) as T
                }
            }
        }
    }
}
