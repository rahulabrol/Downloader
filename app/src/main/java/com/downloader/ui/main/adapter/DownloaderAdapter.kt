package com.downloader.ui.main.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import com.downloader.R
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadStatus
import com.downloader.data.model.Example
import com.downloader.databinding.ItemImageBinding


class DownloaderAdapter(private val listener: Listener) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Listener {
        fun onDownload(item: Example)
        fun onPause(download: Download)
        fun onResume(download: Download)
        fun onRetry(download: Download)
        fun onCancel(download: Download)
    }

    var urlList = listOf<Example>()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    /** Newest download per URL, straight from Room. */
    var downloads = emptyMap<String, Download>()
        set(value) {
            field = value
            notifyItemRangeChanged(0, urlList.size, PAYLOAD_DOWNLOAD_STATE)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_MAIN -> {
                PictureViewHolder(ItemImageBinding.inflate(inflater, parent, false))
            }
            VIEW_LOADING -> {
                LoadingViewHolder(inflater.inflate(R.layout.item_loading, parent, false))
            }
            else -> {
                EmptyViewHolder(inflater.inflate(R.layout.item_empty, parent, false))
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is PictureViewHolder) {
            holder.bind(urlList[position])
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (holder is PictureViewHolder && payloads.isNotEmpty() && payloads.all { it == PAYLOAD_DOWNLOAD_STATE }) {
            // Only the download state changed: leave the image alone.
            holder.bindDownloadState(urlList[position])
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun getItemCount(): Int {
        return if (urlList.isEmpty()) {
            1
        } else {
            urlList.size
        }
    }

    override fun getItemViewType(position: Int): Int {
        return if (urlList.isEmpty()) {
            VIEW_EMPTY
        } else {
            VIEW_MAIN
        }
    }

    inner class PictureViewHolder(private val binding: ItemImageBinding) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.tvDownload.setOnClickListener {
                val item = urlList.getOrNull(bindingAdapterPosition) ?: return@setOnClickListener
                val download = downloads[item.downloadUrl]
                when (download?.status) {
                    null, DownloadStatus.CANCELLED -> listener.onDownload(item)
                    DownloadStatus.QUEUED -> listener.onCancel(download)
                    DownloadStatus.RUNNING -> listener.onPause(download)
                    DownloadStatus.PAUSED -> listener.onResume(download)
                    DownloadStatus.FAILED -> listener.onRetry(download)
                    DownloadStatus.COMPLETED -> Unit
                }
            }
            binding.tvDownload.setOnLongClickListener {
                val item = urlList.getOrNull(bindingAdapterPosition) ?: return@setOnLongClickListener false
                val download = downloads[item.downloadUrl]
                if (download != null && download.status != DownloadStatus.COMPLETED &&
                    download.status != DownloadStatus.CANCELLED
                ) {
                    listener.onCancel(download)
                    true
                } else {
                    false
                }
            }
        }

        fun bind(model: Example) {
            binding.imageView.visibility = View.INVISIBLE
            bindDownloadState(model)
            binding.imageView.load(model.downloadUrl) {
                listener(onSuccess = { _, _ ->
                    binding.imageView.visibility = View.VISIBLE
                })
            }
        }

        fun bindDownloadState(model: Example) {
            val download = downloads[model.downloadUrl]
            val percent = download?.progress?.let { (it * 100).toInt() }
            binding.tvDownload.text = when (download?.status) {
                null, DownloadStatus.CANCELLED -> "↓ ${estimatedSize(model)}"
                DownloadStatus.QUEUED -> if (download.errorMessage != null) "Retrying soon · tap to cancel" else "Queued · tap to cancel"
                DownloadStatus.RUNNING -> if (percent != null) "$percent% · tap to pause" else "Downloading · tap to pause"
                DownloadStatus.PAUSED -> "Paused${percent?.let { " at $it%" } ?: ""} · tap to resume"
                DownloadStatus.FAILED -> "Failed: ${download.errorMessage ?: "unknown error"} · tap to retry"
                DownloadStatus.COMPLETED -> "Saved ✓ ${download.fileName ?: ""}".trim()
            }

            val showProgress = download?.status == DownloadStatus.RUNNING ||
                download?.status == DownloadStatus.PAUSED || download?.status == DownloadStatus.QUEUED
            binding.progressBar.visibility = if (showProgress) View.VISIBLE else View.GONE
            if (showProgress) {
                val indeterminate = percent == null && download?.status != DownloadStatus.PAUSED
                if (binding.progressBar.isIndeterminate != indeterminate) {
                    // Material only allows switching mode while hidden.
                    binding.progressBar.visibility = View.INVISIBLE
                    binding.progressBar.isIndeterminate = indeterminate
                    binding.progressBar.visibility = View.VISIBLE
                }
                if (!indeterminate) binding.progressBar.setProgressCompat(percent ?: 0, true)
            }
        }

        /** Uncompressed size estimate (width × height × 4 bytes), as the original list showed. */
        private fun estimatedSize(model: Example): String {
            val kb = (model.width ?: 0).toLong() * (model.height ?: 0) * 4 / 1024
            return if (kb > 2048) "${kb / 1024} Mb" else "$kb Kb"
        }
    }

    class EmptyViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)
    class LoadingViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

    companion object {
        const val VIEW_EMPTY = 0
        const val VIEW_MAIN = 1
        const val VIEW_LOADING = 2
        private const val PAYLOAD_DOWNLOAD_STATE = "download_state"
    }
}
