package com.razor.drive.data

import android.content.Context
import com.razor.drive.model.MapStyle

/** Provides the local MapLibre style JSON for each [MapStyle]. */
interface MapStyleAssetSource {
    /** Reads the style JSON for [style] from the APK assets. Call off the main thread. */
    fun load(style: MapStyle): String
}

/** Loads the bundled style JSON files from `assets/styles`. */
class AssetMapStyleAssetSource(context: Context) : MapStyleAssetSource {

    private val assets = context.applicationContext.assets

    override fun load(style: MapStyle): String =
        assets.open(style.assetPath).bufferedReader().use { it.readText() }
}
