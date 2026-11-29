package com.downloader.ui.main.adapter

import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import com.downloader.Downloader
import com.downloader.R
import com.downloader.data.model.Example
import com.downloader.databinding.ItemImageBinding
import com.downloader.utils.Utils
import timber.log.Timber


class DownloaderAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var urlList = listOf<Example>()
        set(value) {
            field = value
            notifyDataSetChanged()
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
        private var activityHandler: Handler? = null
        private var downloader: Downloader? = null

        init {
            binding.tvDownload.setOnClickListener {
                urlList[bindingAdapterPosition].downloadUrl?.let { it1 ->
                    if (!Utils.isFileExistsInLocal(it1, itemView.context.getString(R.string.app_name))) {
                        startProgress()
                        downloader = Downloader("$it1.jpg", "image",
                                itemView.context.getString(R.string.app_name), activityHandler)
                    } else {
                        Toast.makeText(itemView.context, "Image exists already", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        private fun startProgress() {
            // Handler defined to received the messages from the thread and update the progress.
            activityHandler = object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    when (msg.what) {
                        Downloader.MESSAGE_UPDATE_PROGRESS_BAR -> {
                            binding.tvDownload.visibility = View.GONE
                            binding.progressBar.visibility = View.VISIBLE
                            binding.progressBar.progress = msg.arg1
                        }
                        Downloader.MESSAGE_CONNECTING_STARTED -> {
                        }
                        Downloader.MESSAGE_DOWNLOAD_STARTED -> {
                            // downloading is started
                            binding.progressBar.visibility = View.VISIBLE
                            binding.progressBar.progress = 0
                            binding.progressBar.max = msg.arg1
                        }
                        Downloader.MESSAGE_DOWNLOAD_COMPLETE -> {
                            urlList[bindingAdapterPosition].isDownloaded = true
                            binding.progressBar.visibility = View.GONE
                            displayMessage("Download Complete")
                            notifyDataSetChanged()
                        }
                        Downloader.MESSAGE_DOWNLOAD_CANCELED -> {
                            downloader?.interrupt()
                            urlList[bindingAdapterPosition].isDownloaded = false
                            binding.progressBar.visibility = View.GONE
                            binding.tvDownload.visibility = View.VISIBLE
                            displayMessage("Download Canceled")
                            notifyDataSetChanged()
                        }
                        Downloader.MESSAGE_ENCOUNTERED_ERROR -> if (msg.obj is String) {
                            urlList[bindingAdapterPosition].isDownloaded = false
                            binding.progressBar.visibility = View.GONE
                            binding.tvDownload.visibility = View.VISIBLE
                            val errorMessage = msg.obj as String
                            displayMessage(errorMessage)
                            notifyDataSetChanged()
                        }
                        else -> {
                        }
                    }
                }
            }
        }

        private fun displayMessage(message: String?) {
            if (message != null) {
                Timber.tag("DownloaderAdapter").e(message)
                Toast.makeText(itemView.context, message, Toast.LENGTH_SHORT).show()
            }
        }

        fun bind(model: Example) {
            binding.imageView.visibility = View.INVISIBLE
            var totalSize = (model.width ?: 0) * (model.height ?: 0) * 4 / 1024
            var sizeText = "$totalSize Kb"
            if (totalSize > 2048) {
                totalSize /= 1024
                sizeText = "$totalSize Mb"
            }
            binding.progressBar.visibility = View.GONE
            binding.tvDownload.visibility = if (model.isDownloaded || Utils.isFileExistsInLocal(model.downloadUrl!!, itemView.context.getString(R.string.app_name))) {
                View.GONE
            } else {
                binding.tvDownload.text = sizeText
                View.VISIBLE
            }
            binding.imageView.load(model.downloadUrl) {
                listener(onSuccess = { _, _ ->
                    binding.imageView.visibility = View.VISIBLE
                    binding.progressBar.visibility = View.GONE
                })
            }
        }
    }

    class EmptyViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)
    class LoadingViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

    companion object {
        const val VIEW_EMPTY = 0
        const val VIEW_MAIN = 1
        const val VIEW_LOADING = 2
        const val THUMBSIZE = 64
    }
}
