package com.razor.drive.data.places

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.SavedPlaces
import com.razor.drive.model.mergeRecent
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Stores the Home and Work shortcuts and the recent destinations list. */
interface SavedPlacesRepository {
    val savedPlaces: Flow<SavedPlaces>

    /** Puts [place] at the top of the recent destinations list. */
    suspend fun addRecent(place: PlaceResult)

    /** Saves [place] as [shortcut], or clears the shortcut when [place] is null. */
    suspend fun setShortcut(shortcut: PlaceShortcut, place: PlaceResult?)
}

private val Context.placesDataStore: DataStore<Preferences> by preferencesDataStore(name = "razor_places")

/** [SavedPlacesRepository] backed by Jetpack DataStore, with JSON-encoded places. */
class DataStoreSavedPlacesRepository(context: Context) : SavedPlacesRepository {

    private val dataStore = context.applicationContext.placesDataStore

    override val savedPlaces: Flow<SavedPlaces> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences ->
            SavedPlaces(
                home = PlaceResultCodec.decode(preferences[Keys.HOME]),
                work = PlaceResultCodec.decode(preferences[Keys.WORK]),
                recents = PlaceResultCodec.decodeList(preferences[Keys.RECENTS]),
            )
        }

    override suspend fun addRecent(place: PlaceResult) {
        dataStore.edit { preferences ->
            val current = PlaceResultCodec.decodeList(preferences[Keys.RECENTS])
            preferences[Keys.RECENTS] = PlaceResultCodec.encodeList(mergeRecent(current, place))
        }
    }

    override suspend fun setShortcut(shortcut: PlaceShortcut, place: PlaceResult?) {
        dataStore.edit { preferences ->
            val key = when (shortcut) {
                PlaceShortcut.HOME -> Keys.HOME
                PlaceShortcut.WORK -> Keys.WORK
            }
            if (place == null) {
                preferences.remove(key)
            } else {
                preferences[key] = PlaceResultCodec.encode(place)
            }
        }
    }

    private object Keys {
        val HOME = stringPreferencesKey("home_place")
        val WORK = stringPreferencesKey("work_place")
        val RECENTS = stringPreferencesKey("recent_places")
    }
}
