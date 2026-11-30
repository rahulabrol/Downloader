package com.downloader.ui.main.view

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.downloader.R
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadGroup
import com.downloader.data.model.Example
import com.downloader.databinding.ActivityDownloadBinding
import com.downloader.ui.main.adapter.DownloaderAdapter
import com.downloader.ui.main.viewmodel.MainViewModel
import com.downloader.utils.Status
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * Picsum browser. Temporary View-based screen until the Compose UI in Phase 5;
 * downloads now go through DownloadManager and their state comes from Room.
 */
@AndroidEntryPoint
class DownloadActivity : AppCompatActivity() {

    private companion object {
        val maxConcurrentItems = mapOf(R.id.max_1 to 1, R.id.max_2 to 2, R.id.max_3 to 3, R.id.max_4 to 4, R.id.max_5 to 5)
    }

    private val viewModel: MainViewModel by viewModels()

    private lateinit var binding: ActivityDownloadBinding

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            val label = it.lastPathSegment?.substringAfter(':')?.ifBlank { null } ?: getString(R.string.save_to_folder)
            viewModel.setDestination(Destination.Folder(it.toString()), label)
        }
    }

    // Android 13+: asked the first time the user starts a download, so the request has context.
    // Downloads work either way; without it there are just no notifications.
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun askForNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Android 9 and below need this to write to the public folders; without it files go to the
    // app's own folder on shared storage instead.
    private val requestStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val downloaderAdapter by lazy {
        DownloaderAdapter(object : DownloaderAdapter.Listener {
            override fun onDownload(item: Example) {
                askForNotificationsIfNeeded()
                item.downloadUrl?.let(viewModel::download)
            }
            override fun onPause(download: Download) = viewModel.pause(download)
            override fun onResume(download: Download) = viewModel.resume(download)
            override fun onRetry(download: Download) = viewModel.retry(download)
            override fun onCancel(download: Download) = viewModel.cancel(download)
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Targeting Android 15+ draws edge-to-edge; keep the list clear of the navigation bar.
        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerView) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(bottom = bars.bottom)
            insets
        }

        binding.recyclerView.apply {
            val manager = LinearLayoutManager(this@DownloadActivity)
            layoutManager = manager
            clipToPadding = false
            addItemDecoration(DividerItemDecoration(context, manager.orientation))
            adapter = downloaderAdapter
            // Progress updates rebind rows several times a second; skip the change cross-fade.
            itemAnimator = null
        }

        setupObservers()

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_download, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val checkedId = when (viewModel.destination.value) {
            Destination.Downloads -> R.id.save_downloads
            Destination.AppStorage -> R.id.save_app_storage
            is Destination.Folder -> R.id.save_folder
            Destination.ByFileType, null -> R.id.save_by_file_type
        }
        menu.findItem(checkedId)?.isChecked = true

        viewModel.schedulingConfig.value?.let { config ->
            maxConcurrentItems.entries.firstOrNull { it.value == config.maxConcurrent }
                ?.let { menu.findItem(it.key)?.isChecked = true }
            menu.findItem(R.id.menu_wifi_only)?.isChecked = config.wifiOnly
            menu.findItem(R.id.menu_battery)?.isChecked = config.waitWhileBatteryLow
        }
        menu.findItem(R.id.menu_batch)?.isVisible = viewModel.latestGroup.value != null
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        maxConcurrentItems[item.itemId]?.let {
            viewModel.setMaxConcurrent(it)
            return true
        }
        val group: DownloadGroup? = viewModel.latestGroup.value
        when (item.itemId) {
            R.id.menu_download_all -> {
                askForNotificationsIfNeeded()
                viewModel.downloadAll(downloaderAdapter.urlList.mapNotNull { it.downloadUrl }, getString(R.string.download_all_batch_name))
                return true
            }
            R.id.menu_wifi_only -> {
                viewModel.setWifiOnly(!item.isChecked)
                return true
            }
            R.id.menu_battery -> {
                viewModel.setWaitWhileBatteryLow(!item.isChecked)
                return true
            }
            R.id.batch_pause, R.id.batch_resume, R.id.batch_retry, R.id.batch_cancel -> {
                group ?: return true
                when (item.itemId) {
                    R.id.batch_pause -> viewModel.pauseGroup(group)
                    R.id.batch_resume -> viewModel.resumeGroup(group)
                    R.id.batch_retry -> viewModel.retryGroup(group)
                    else -> viewModel.cancelGroup(group)
                }
                return true
            }
        }

        val destination = when (item.itemId) {
            R.id.save_by_file_type -> Destination.ByFileType
            R.id.save_downloads -> Destination.Downloads
            R.id.save_app_storage -> Destination.AppStorage
            R.id.save_folder -> {
                pickFolder.launch(null)
                return true
            }
            else -> return super.onOptionsItemSelected(item)
        }
        viewModel.setDestination(destination, item.title.toString())
        return true
    }

    private fun batchSummary(group: DownloadGroup): String {
        val base = when {
            group.activeFiles > 0 -> getString(
                R.string.batch_progress, group.name, group.completedFiles, group.totalFiles, group.activeFiles,
            )
            group.pausedFiles > 0 -> getString(
                R.string.batch_progress_paused, group.name, group.completedFiles, group.totalFiles,
            )
            else -> getString(R.string.batch_progress_done, group.name, group.completedFiles, group.totalFiles)
        }
        return if (group.failedFiles > 0) base + getString(R.string.batch_progress_failed, group.failedFiles) else base
    }

    private fun setupObservers() {
        viewModel.getUsers().observe(this) {
            it?.let { resource ->
                when (resource.status) {
                    Status.SUCCESS -> {
                        binding.recyclerView.visibility = View.VISIBLE
                        binding.viewLoading.root.visibility = View.GONE
                        resource.data?.let {
                            downloaderAdapter.urlList = it
                        }
                    }
                    Status.ERROR -> {
                        binding.recyclerView.visibility = View.VISIBLE
                        binding.viewLoading.root.visibility = View.GONE
                        //empty list shown
                        downloaderAdapter.urlList = arrayListOf()
                        Toast.makeText(this, it.message, Toast.LENGTH_LONG).show()
                    }
                    Status.LOADING -> {
                        binding.viewLoading.root.visibility = View.VISIBLE
                        binding.recyclerView.visibility = View.GONE
                    }
                }
            }
        }

        viewModel.downloadsByUrl.observe(this) { downloaderAdapter.downloads = it }
        viewModel.destination.observe(this) { invalidateOptionsMenu() }
        viewModel.schedulingConfig.observe(this) { invalidateOptionsMenu() }
        viewModel.latestGroup.observe(this) { group ->
            supportActionBar?.subtitle = group?.let(::batchSummary)
            invalidateOptionsMenu()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.messages.collect { message ->
                    val text = when (message) {
                        is MainViewModel.UiMessage.Text -> message.text
                        is MainViewModel.UiMessage.Resource -> getString(message.resId, *message.args.toTypedArray())
                    }
                    Toast.makeText(this@DownloadActivity, text, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
