package ca.pkay.rcloneexplorer.RecyclerViewAdapters

import android.content.Context
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.RemoteConfig.ProviderListFragment
import ca.pkay.rcloneexplorer.rclone.Provider

class RemoteConfigListItemAdapter(
    private val mProvider: ArrayList<Provider>,
    private val mContext: Context,
    private var mSelectionChange: ProviderListFragment.SelectionChangedListener,
    private val mPreselection: String?
): RecyclerView.Adapter<RemoteConfigListItemAdapter.ViewHolder>() {

    private var mSelectedProviderName: String? = mPreselection?.lowercase(java.util.Locale.ROOT)
    private var mPreselectionNotified: Boolean = false
    private val onSurfaceTint: ColorStateList? by lazy {
        val tv = TypedValue()
        if (mContext.theme.resolveAttribute(R.attr.colorOnSurface, tv, true)) {
            ColorStateList.valueOf(tv.data)
        } else {
            null
        }
    }

    fun updateProviders(newProviders: List<Provider>) {
        mProvider.clear()
        mProvider.addAll(newProviders)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(viewGroup: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(viewGroup.context)
            .inflate(R.layout.config_list_item_template, viewGroup, false)

        return ViewHolder(view)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, position: Int) {

        val provider = mProvider[position]

        viewHolder.titleTextview.text = provider.getNameCapitalized()
        viewHolder.descriptionTextview.text = provider.description
        val iconRes = getIconIfAvailable(provider.name)
        viewHolder.icon.setImageDrawable(ContextCompat.getDrawable(mContext, iconRes))
        if (iconRes == R.drawable.ic_rclone_logo) {
            onSurfaceTint?.let { ImageViewCompat.setImageTintList(viewHolder.icon, it) }
        } else {
            ImageViewCompat.setImageTintList(viewHolder.icon, null)
        }

        viewHolder.isSelectedButton.isChecked = provider.name == mSelectedProviderName

        viewHolder.itemView.setOnClickListener {
            setSelected(provider)
        }
        viewHolder.isSelectedButton.setOnClickListener {
            setSelected(provider)
        }

        if (!mPreselectionNotified && mSelectedProviderName != null && provider.name == mSelectedProviderName) {
            mPreselectionNotified = true
            mSelectionChange.onProviderChanged(provider)
        }
    }

    override fun getItemCount() = mProvider.size

    private fun setSelected(provider: Provider) {
        val previous = mSelectedProviderName
        mSelectedProviderName = provider.name
        if (previous != null) {
            val prevIdx = mProvider.indexOfFirst { it.name == previous }
            if (prevIdx >= 0) notifyItemChanged(prevIdx)
        }
        val newIdx = mProvider.indexOfFirst { it.name == provider.name }
        if (newIdx >= 0) notifyItemChanged(newIdx)
        mSelectionChange.onProviderChanged(provider)
    }

    private fun getIconIfAvailable(providerName: String ): Int {
        return when(providerName) {
            "box" -> R.drawable.ic_box
            "b2" -> R.drawable.ic_backblaze_b2_black
            "s3" -> R.drawable.ic_amazon
            "dropbox" -> R.drawable.ic_dropbox
            "pcloud" -> R.drawable.ic_pcloud
            "sftp" -> R.drawable.ic_terminal
            "yandex" -> R.drawable.ic_yandex_mono
            "webdav" -> R.drawable.ic_webdav
            "onedrive" -> R.drawable.ic_onedrive
            "alias" -> R.drawable.ic_rclone_logo
            "crypt" -> R.drawable.ic_lock_black
            "azureblob" -> R.drawable.ic_azure_storage_blob_logo
            "cache" -> R.drawable.ic_rclone_logo
            "local" -> R.drawable.ic_tablet_cellphone
            "drive" -> R.drawable.ic_google_drive
            "google photos" -> R.drawable.ic_google_photos
            "union" -> R.drawable.ic_union_24dp
            "mega" -> R.drawable.ic_mega_logo_black
            else -> {
                R.drawable.ic_cloud
            }
        }
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val isSelectedButton: RadioButton
        val titleTextview: TextView
        val descriptionTextview: TextView
        val icon: ImageView

        init {
            isSelectedButton = view.findViewById(R.id.provider_rb)
            titleTextview = view.findViewById(R.id.provider_tv)
            descriptionTextview = view.findViewById(R.id.provider_summary)
            icon = view.findViewById(R.id.providerIcon)
        }
    }
}
