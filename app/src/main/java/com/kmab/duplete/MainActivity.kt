package com.kmab.duplete

import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private val library: AudioLibrary by viewModels()
    private val permission get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private var granted by mutableStateOf(false)
    private var settingsNeeded by mutableStateOf(false)
    private var denied by mutableStateOf(false)
    private val requestAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        getPreferences(MODE_PRIVATE).edit().putBoolean("requestedAudio", true).apply()
        refreshPermission()
        if (allowed) library.scan(true)
    }
    private val chooseFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { library.add(listOf(it), granted) }
    }
    private val chooseFiles = registerForActivityResult(object : ActivityResultContracts.OpenMultipleDocuments() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).putExtra(DocumentsContract.EXTRA_INITIAL_URI, pickerLocation())
    }) { uris ->
        library.add(uris, granted)
    }

    private fun pickerLocation(): Uri {
        val tree = library.sources.value.lastOrNull { DocumentsContract.isTreeUri(it.uri) }?.uri
        return if (tree == null) DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")
        else DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    }

    private fun requestDeviceAccess() {
        if (settingsNeeded) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        else requestAudio.launch(permission)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        refreshPermission()
        setContent {
            val state by library.state.collectAsState()
            val sources by library.sources.collectAsState()
            val settings by library.settings.collectAsState()
            val groups by library.groups.collectAsState()
            val overrides by library.overrides.collectAsState()
            LibraryScreen(state, granted, denied, settingsNeeded, sources, settings,
                groups = groups, overrides = overrides, groupFiles = library::group, separate = library::separate,
                reset = library::resetGrouping,
                onConfigure = { library.configure(it, granted) },
                onAction = { if (granted || sources.isNotEmpty()) library.scan(granted) else requestDeviceAccess() },
                onCancel = library::cancel,
                onFolder = { chooseFolder.launch(pickerLocation()) },
                onFiles = { chooseFiles.launch(arrayOf("*/*")) },
                onRemove = { library.remove(it, granted) },
                onPermission = ::requestDeviceAccess,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
    }

    private fun refreshPermission() {
        val previouslyGranted = granted
        granted = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        denied = !granted && getPreferences(MODE_PRIVATE).getBoolean("requestedAudio", false)
        settingsNeeded = denied && !shouldShowRequestPermissionRationale(permission)
        if (previouslyGranted && !granted) library.forgetResults()
    }
}
