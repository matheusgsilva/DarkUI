package com.matheus.darkui.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.matheus.darkui.data.AppScanner
import com.matheus.darkui.engine.DarkIconEngine
import com.matheus.darkui.engine.IconCache
import com.matheus.darkui.export.IconExporter
import com.matheus.darkui.model.AppIconItem
import com.matheus.darkui.model.SmartIconResult
import com.matheus.darkui.pack.GeneratedPackBuilder
import com.matheus.darkui.pack.NewApps
import com.matheus.darkui.pack.NewAppsJob
import com.matheus.darkui.pack.PackInstaller
import com.matheus.darkui.pack.ThemeParkLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class DarkUiViewModel(application: Application) : AndroidViewModel(application) {
    data class UiState(
        val apps: List<AppIconItem> = emptyList(),
        val query: String = "",
        val busy: Boolean = false,
        val progress: Float = 0f,
        val status: String = "Detectando aplicativos…",
        val builtApk: File? = null,
        val generatedPackInstalled: Boolean = false,
        val themeParkInstalled: Boolean = false
    )

    private val appContext = application.applicationContext
    private val scanner = AppScanner(appContext)
    private val engine = DarkIconEngine()
    private val cache = IconCache(appContext)
    private val packBuilder = GeneratedPackBuilder(appContext)
    private val installer = PackInstaller(appContext)
    private val themePark = ThemeParkLauncher(appContext)
    private val exporter = IconExporter(appContext)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val newApps = NewApps(appContext)
    private var waitingForPermission = false
    private var buildAfterScan = false
    private var scannedPackages: Set<String>? = null

    init {
        installer.listen { status, detail ->
            refreshExternalState()
            if (status == PackageInstaller.STATUS_SUCCESS) newApps.dismiss()
            _state.update { it.copy(status = PackInstaller.describe(status, detail)) }
        }
        refreshExternalState()
        scanApps()
    }

    fun scanApps() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    busy = true,
                    progress = 0f,
                    status = "Lendo aplicativos instalados…",
                    builtApk = null
                )
            }

            val scanResult = runCatching {
                withContext(Dispatchers.IO) {
                    scannedPackages = scanner.launcherPackages()
                    scanner.scan().map { AppIconItem(it) }
                }
            }

            val apps = scanResult.getOrElse { error ->
                buildAfterScan = false
                _state.update {
                    it.copy(
                        busy = false,
                        progress = 0f,
                        status = "Falha ao ler aplicativos: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
                return@launch
            }

            _state.update {
                it.copy(
                    apps = apps,
                    status = "${apps.size} apps encontrados. Criando aparência Dark…"
                )
            }
            generateAll(force = false)
            buildIfRequested()
        }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun regenerateAll() {
        if (_state.value.busy) return
        cache.clear()
        viewModelScope.launch { generateAll(force = true) }
    }

    fun exportIcons() {
        if (_state.value.busy || _state.value.apps.none { it.generated != null }) return

        viewModelScope.launch {
            _state.update {
                it.copy(
                    busy = true,
                    status = "Exportando ícones Dark para Pictures/DarkUI…"
                )
            }

            val count = withContext(Dispatchers.IO) {
                exporter.export(_state.value.apps)
            }

            _state.update {
                it.copy(
                    busy = false,
                    status = if (count > 0) {
                        "$count ícones Dark exportados."
                    } else {
                        "Exportação requer Android 10 ou superior."
                    }
                )
            }
        }
    }

    fun buildPack() {
        if (_state.value.busy || _state.value.apps.none { it.generated != null }) return

        viewModelScope.launch {
            _state.update {
                it.copy(
                    busy = true,
                    progress = 0f,
                    status = "Montando o pack DarkUI Generated…"
                )
            }

            val result = runCatching {
                withContext(Dispatchers.IO) {
                    packBuilder.build(_state.value.apps)
                }
            }

            result.onSuccess { built ->
                _state.update {
                    it.copy(
                        busy = false,
                        progress = 1f,
                        builtApk = built.apk,
                        status = "Pack pronto: ${built.iconCount} apps / ${built.componentCount} atalhos."
                    )
                }
                installBuiltPack()
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        busy = false,
                        status = "Falha ao gerar pack: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun requestInstallPermission() {
        getApplication<Application>().startActivity(installer.permissionIntent())
    }

    fun installBuiltPack() {
        val apk = _state.value.builtApk ?: return
        if (_state.value.busy) return
        refreshExternalState()

        if (!installer.canInstallPackages()) {
            waitingForPermission = true
            _state.update {
                it.copy(
                    status = "Autorize ‘Instalar apps desconhecidos’ para o DarkUI e volte aqui."
                )
            }
            requestInstallPermission()
            return
        }

        viewModelScope.launch {
            // Set before the answer from Android can arrive, so it is not overwritten.
            _state.update { it.copy(busy = true, status = "Instalando o pack… Confirme se o Android perguntar.") }
            val error = runCatching {
                withContext(Dispatchers.IO) { installer.install(apk) }
            }.exceptionOrNull()
            _state.update {
                it.copy(
                    busy = false,
                    status = if (error == null) {
                        it.status
                    } else {
                        "Falha ao instalar: ${error.message ?: error.javaClass.simpleName}"
                    }
                )
            }
        }
    }

    /** Back from another screen: the permission may have been granted there. */
    fun onResume() {
        refreshExternalState()
        if (waitingForPermission && installer.canInstallPackages()) {
            waitingForPermission = false
            installBuiltPack()
            return
        }
        if (_state.value.generatedPackInstalled) NewAppsJob.schedule(appContext)
        scanIfAppsChanged()
    }

    private fun scanIfAppsChanged() {
        viewModelScope.launch {
            val now = withContext(Dispatchers.IO) {
                runCatching { scanner.launcherPackages() }.getOrNull()
            } ?: return@launch
            if (scannedPackages != null && now != scannedPackages) scanApps()
        }
    }

    /** From the notification about new apps: scan, make the icons and install. */
    fun updatePack() {
        buildAfterScan = true
        scanApps()
    }

    override fun onCleared() {
        installer.close()
    }

    fun openThemePark() {
        refreshExternalState()
        val intent = themePark.launchIntent()

        if (intent != null) {
            getApplication<Application>().startActivity(intent)
            _state.update {
                it.copy(
                    status = "No Theme Park: Icons → Create new → Iconpack → DarkUI Generated → Apply."
                )
            }
        } else {
            runCatching {
                getApplication<Application>().startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("samsungapps://ProductDetail/${ThemeParkLauncher.THEME_PARK_PACKAGE}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }

            _state.update {
                it.copy(
                    status = "Theme Park não foi encontrado. Instale/ative o módulo Theme Park do Good Lock."
                )
            }
        }
    }

    fun refreshExternalState() {
        _state.update {
            it.copy(
                generatedPackInstalled = installer.isGeneratedPackInstalled(),
                themeParkInstalled = themePark.isInstalled()
            )
        }
    }

    private suspend fun generateAll(force: Boolean) {
        val snapshot = _state.value.apps

        if (snapshot.isEmpty()) {
            _state.update {
                it.copy(
                    busy = false,
                    status = "Nenhum app com ícone de launcher foi encontrado."
                )
            }
            return
        }

        _state.update {
            it.copy(
                busy = true,
                progress = 0f,
                status = "Separando fundo e símbolo dos ícones…",
                builtApk = null
            )
        }

        val output = snapshot.toMutableList()
        var failures = 0

        withContext(Dispatchers.Default) {
            output.indices.forEach { index ->
                val item = output[index]
                val generated = runCatching {
                    generateItem(item, force)
                }.getOrNull()

                if (generated == null) failures++
                output[index] = item.copy(generated = generated)

                if (index % 4 == 0 || index == output.lastIndex) {
                    _state.update {
                        it.copy(
                            apps = output.toList(),
                            progress = (index + 1f) / output.size,
                            status = "Gerando Dark… ${index + 1}/${output.size}"
                        )
                    }
                }
            }
        }

        val generatedCount = output.count { it.generated != null }
        val missing = withContext(Dispatchers.IO) {
            runCatching { newApps.missing().size }.getOrDefault(0)
        }
        _state.update {
            it.copy(
                apps = output,
                busy = false,
                progress = 1f,
                status = if (missing > 0) {
                    "Apps novos fora do pack: $missing. Toque em “Gerar e instalar”."
                } else if (failures == 0) {
                    "$generatedCount ícones Dark prontos."
                } else {
                    "$generatedCount ícones Dark prontos; $failures falharam."
                }
            )
        }
    }

    private fun buildIfRequested() {
        if (!buildAfterScan) return
        buildAfterScan = false
        buildPack()
    }

    private fun generateItem(item: AppIconItem, force: Boolean): SmartIconResult {
        if (!force) {
            cache.get(item.app.packageName, item.app.versionCode)?.let {
                return SmartIconResult(
                    bitmap = it,
                    method = "pronto"
                )
            }
        }

        val generated = engine.generate(item.app.sourceDrawable)

        cache.put(
            packageName = item.app.packageName,
            versionCode = item.app.versionCode,
            bitmap = generated.bitmap
        )

        return generated
    }
}
