package ca.pkay.rcloneexplorer.util

import android.os.Bundle
import android.os.Parcel

object LargeParcel {
    @JvmStatic
    fun calculateBundleSize(bundle: Bundle): Int {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }
}
