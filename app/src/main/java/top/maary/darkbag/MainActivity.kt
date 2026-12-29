/*
 * Copyright 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package top.maary.darkbag

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import top.maary.darkbag.databinding.ActivityMainBinding
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.ShareUtils
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.google.android.material.color.DynamicColors

const val KEY_EVENT_ACTION = "key_event_action"
const val KEY_EVENT_EXTRA = "key_event_extra"

/**
 * Main entry point into our app. This app follows the single-activity pattern, and all
 * functionality is implemented in the form of fragments.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var activityMainBinding: ActivityMainBinding
    private var toolbarHeightWithInsets = 0
    private var currentDestId = -1
    private var isFloatingToolbarForcedHidden = false
    private var activeVolumeLongPressKeyCode: Int? = null

    // State flow to broadcast the toolbar's effective height (including bottom margin) to fragments that need it for padding (like PlaygroundGalleryFragment)
    private val _toolbarHeightFlow = MutableStateFlow(0)
    val toolbarHeightFlow: StateFlow<Int> = _toolbarHeightFlow

    private val isAllowedDestination: Boolean
        get() = currentDestId == R.id.camera_fragment || currentDestId == R.id.playground_gallery_fragment

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        DynamicColors.applyToActivityIfAvailable(this)
        activityMainBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(activityMainBinding.root)

        setupFloatingToolbar()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SettingsRepository.getInstance(this@MainActivity).preferences.collect {
                    updateFloatingToolbarVisibility()
                }
            }
        }
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finishAfterTransition()
                }
            })
        }
    }

    private fun setupFloatingToolbar() {
        val navHostFragment = supportFragmentManager.findFragmentById(R.id.fragment_container) as? NavHostFragment
        val navController = navHostFragment?.navController ?: return

        val toolbarLayout = activityMainBinding.floatingToolbar
        val btnCamera = activityMainBinding.floatingToolbarButtonCamera
        val btnPlayground = activityMainBinding.floatingToolbarButtonPlayground

        // Handle window insets for edge-to-edge
        ViewCompat.setOnApplyWindowInsetsListener(toolbarLayout) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updateLayoutParams<MarginLayoutParams> {
                val baseMargin = (16 * view.context.resources.displayMetrics.density).toInt()
                bottomMargin = baseMargin + systemBars.bottom
            }

            // Wait for next layout pass to measure actual height
            view.post {
                if (view.visibility == View.VISIBLE) {
                    val lp = view.layoutParams as MarginLayoutParams
                    toolbarHeightWithInsets = view.height + lp.topMargin + lp.bottomMargin
                } else {
                    if (isAllowedDestination || isFloatingToolbarForcedHidden) {
                        toolbarHeightWithInsets = 0
                    }
                }
                _toolbarHeightFlow.value = toolbarHeightWithInsets
            }
            insets
        }

        btnCamera.setOnClickListener {
            if (currentDestId == R.id.camera_fragment) {
                btnCamera.isChecked = true
            } else {
                navController.navigate(R.id.camera_fragment, null, NavOptions.Builder()
                    .setPopUpTo(R.id.nav_graph, true)
                    .build())
            }
        }

        btnPlayground.setOnClickListener {
            if (currentDestId == R.id.playground_gallery_fragment) {
                btnPlayground.isChecked = true
            } else {
                navController.navigate(R.id.playground_gallery_fragment, null, NavOptions.Builder()
                    .setPopUpTo(R.id.nav_graph, true)
                    .build())
            }
        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            currentDestId = destination.id
            isFloatingToolbarForcedHidden = false // Reset forced hidden state on navigation
            updateFloatingToolbarVisibility()
        }
    }

    fun setFloatingToolbarForcedHidden(hidden: Boolean) {
        if (isFloatingToolbarForcedHidden != hidden) {
            isFloatingToolbarForcedHidden = hidden
            updateFloatingToolbarVisibility()
        }
    }

    private fun updateFloatingToolbarVisibility() {
        val current = SettingsRepository.getInstance(this).current()
        val enableCamera = current.enableCamera
        val enablePlayground = current.enablePlayground

        val toolbarLayout = activityMainBinding.floatingToolbar
        val btnCamera = activityMainBinding.floatingToolbarButtonCamera
        val btnPlayground = activityMainBinding.floatingToolbarButtonPlayground

        btnCamera.visibility = if (enableCamera) View.VISIBLE else View.GONE
        btnPlayground.visibility = if (enablePlayground) View.VISIBLE else View.GONE

        // Retired: CameraFragment has btn_bento_playground and PlaygroundGalleryFragment has its own top Bento navigation
        toolbarLayout.visibility = View.GONE
        toolbarHeightWithInsets = 0
        _toolbarHeightFlow.value = 0

        btnCamera.isChecked = currentDestId == R.id.camera_fragment
        btnPlayground.isChecked = currentDestId == R.id.playground_gallery_fragment
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val navHostFragment = supportFragmentManager.findFragmentById(R.id.fragment_container) as? NavHostFragment
        val navController = navHostFragment?.navController ?: return

        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val action = intent.action
            intent.action = null // Prevent re-triggering immediately
            lifecycleScope.launch {
                val intentCopy = Intent(intent).apply { this.action = action }
                val paths = top.maary.darkbag.utils.ShareUtils.processShareIntent(this@MainActivity, intentCopy)
                if (paths.isNotEmpty()) {
                    val navOptions = NavOptions.Builder()
                        .setPopUpTo(R.id.permissions_fragment, true)
                        .build()
                    if (paths.size == 1) {
                        val bundle = android.os.Bundle().apply {
                            putStringArray("playground_dng_paths", paths.toTypedArray())
                        }
                        navController.navigate(R.id.playground_viewer_fragment, bundle, navOptions)
                    } else {
                        if (navController.currentDestination?.id != R.id.playground_gallery_fragment) {
                            navController.navigate(R.id.playground_gallery_fragment, null, navOptions)
                        }
                    }
                } else {
                    // Fallback to default destination if no valid DNG file was imported
                    if (navController.currentDestination?.id == R.id.permissions_fragment) {
                        val settingsRepo = SettingsRepository.getInstance(this@MainActivity)
                        settingsRepo.awaitHydrated()
                        val defaultStartup = settingsRepo.current().defaultStartupPage
                        if (defaultStartup == PreferenceKeys.STARTUP_PLAYGROUND) {
                            navController.navigate(R.id.playground_gallery_fragment)
                        } else {
                            navController.navigate(R.id.camera_fragment)
                        }
                    }
                }
            }
            return
        }

        when (intent.getStringExtra(SHORTCUT_EXTRA_KEY)) {
            SHORTCUT_VALUE_SETTINGS -> {
                if (navController.currentDestination?.id != R.id.settings_fragment) {
                    navController.navigate(R.id.settings_fragment)
                }
                return
            }
            SHORTCUT_VALUE_PLAYGROUND -> {
                if (navController.currentDestination?.id != R.id.playground_gallery_fragment) {
                    navController.navigate(R.id.playground_gallery_fragment)
                }
                return
            }
            SHORTCUT_VALUE_CAMERA -> {
                if (navController.currentDestination?.id != R.id.camera_fragment) {
                    navController.navigate(R.id.camera_fragment)
                }
                return
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateFloatingToolbarVisibility()
    }

    override fun onPause() {
        releaseActiveVolumeLongPressIfNeeded()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            releaseActiveVolumeLongPressIfNeeded()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            top.maary.darkbag.processor.ColorProcessor.clearSabreTexturePoolAsync()
        }
    }

    private fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    private fun releaseActiveVolumeLongPressIfNeeded() {
        if (activeVolumeLongPressKeyCode != null) {
            activeVolumeLongPressKeyCode = null
            (application as MainApplication).cameraVolumeKeyFlow
                .tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterLongPressRelease)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isVolumeKey(keyCode) || currentDestId != R.id.camera_fragment) {
            return super.onKeyDown(keyCode, event)
        }
        val prefs = SettingsRepository.getInstance(this).current()
        val app = application as MainApplication
        return when (prefs.volumeKeyAction) {
            PreferenceKeys.VOLUME_KEY_ACTION_VOLUME -> super.onKeyDown(keyCode, event)
            PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER -> {
                if (prefs.shutterLongPressAction == PreferenceKeys.SHUTTER_LONG_PRESS_DISABLED) {
                    if (event.repeatCount == 0) {
                        app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterTap)
                    }
                } else if (event.repeatCount == 0) {
                    event.startTracking()
                }
                true
            }
            PreferenceKeys.VOLUME_KEY_ACTION_ZOOM -> {
                if (event.repeatCount == 0) {
                    val delta = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
                    app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.Step(delta))
                }
                true
            }
            PreferenceKeys.VOLUME_KEY_ACTION_EV -> {
                if (event.repeatCount == 0 || event.repeatCount % 2 == 0) {
                    val delta = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
                    app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.Step(delta))
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (isVolumeKey(keyCode) && currentDestId == R.id.camera_fragment) {
            val prefs = SettingsRepository.getInstance(this).current()
            if (prefs.volumeKeyAction == PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER &&
                prefs.shutterLongPressAction != PreferenceKeys.SHUTTER_LONG_PRESS_DISABLED
            ) {
                activeVolumeLongPressKeyCode = keyCode
                (application as MainApplication).cameraVolumeKeyFlow
                    .tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterLongPressStart)
                return true
            }
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isVolumeKey(keyCode)) {
            return super.onKeyUp(keyCode, event)
        }
        val app = application as MainApplication
        if (activeVolumeLongPressKeyCode == keyCode) {
            activeVolumeLongPressKeyCode = null
            app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterLongPressRelease)
            return true
        }
        if (currentDestId == R.id.camera_fragment) {
            val prefs = SettingsRepository.getInstance(this).current()
            if (prefs.volumeKeyAction == PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER &&
                (event.flags and KeyEvent.FLAG_CANCELED_LONG_PRESS) != 0
            ) {
                app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterLongPressRelease)
                return true
            }
            return when (prefs.volumeKeyAction) {
                PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER -> {
                    if (event.isTracking && !event.isCanceled) {
                        app.cameraVolumeKeyFlow.tryEmit(top.maary.darkbag.camera.CameraVolumeKeyEvent.ShutterTap)
                    }
                    true
                }
                PreferenceKeys.VOLUME_KEY_ACTION_ZOOM,
                PreferenceKeys.VOLUME_KEY_ACTION_EV -> true
                else -> super.onKeyUp(keyCode, event)
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    companion object {
        const val SHORTCUT_EXTRA_KEY = "shortcut"
        const val SHORTCUT_VALUE_SETTINGS = "settings"
        const val SHORTCUT_VALUE_PLAYGROUND = "playground"
        const val SHORTCUT_VALUE_CAMERA = "camera"
    }

}
