package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.R
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import java.util.UUID

@kotlinx.serialization.Serializable
internal data class FilePlace(val server:String,val path:List<String>,val name:String,val file:String="") {
    fun encode()=Json.encodeToString(this)
    companion object {
        fun decode(raw:String?):FilePlace?=raw?.let { runCatching { Json.decodeFromString<FilePlace>(it) }.getOrNull() }
    }
}

internal class FilePlaces(context:Context,type:String) {
    val prefs=context.getSharedPreferences("places_"+type,Context.MODE_PRIVATE)
    var favorites by mutableStateOf(prefs.getStringSet("favorites",emptySet()).orEmpty().mapNotNull { FilePlace.decode(it) }.toSet())
    fun toggle(place:FilePlace) {
        favorites=if(place in favorites) favorites-place else favorites+place
        prefs.edit().putStringSet("favorites",favorites.map { it.encode() }.toSet()).apply()
    }
    fun last()=FilePlace.decode(prefs.getString("last",null))
    fun save(place:FilePlace?) { prefs.edit().putString("last",place?.encode()).apply() }
}

@Composable
internal fun rememberPlaces(type:String):FilePlaces {
    val context=LocalContext.current.applicationContext
    return remember(type) { FilePlaces(context,type) }
}

@Composable
internal fun savedGrid(prefs:SharedPreferences,folder:String):LazyGridState {
    val key=remember(folder) { UUID.nameUUIDFromBytes(folder.toByteArray()).toString() }
    val grid=remember(key) { LazyGridState(prefs.getInt(key,0),prefs.getInt(key+"y",0)) }
    LaunchedEffect(grid) {
        snapshotFlow { if(grid.isScrollInProgress || grid.layoutInfo.totalItemsCount==0) null
            else grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset }.collect { pos ->
            if(pos!=null) prefs.edit().putInt(key,pos.first).putInt(key+"y",pos.second).apply()
        }
    }
    return grid
}

@Composable
internal fun FavoriteBar(places:FilePlaces,open:(FilePlace)->Unit) {
    if(places.favorites.isEmpty()) return
    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        items(places.favorites.toList()) { place ->
            val shape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(GlassButton)
                    .border(1.dp, GlassInk.copy(alpha = 0.14f), shape)
                    .gazeHoverHighlight(shape)
                    .clickable { open(place) }
                    .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_star),
                    contentDescription = null,
                    tint = Color(0xFFFFD789),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = place.name.take(24),
                    style = PicoTheme.typography.bodySmall,
                    color = GlassInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(GlassInk.copy(alpha = 0.10f))
                        .gazeHoverHighlight(RoundedCornerShape(999.dp))
                        .clickable { places.toggle(place) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "移除收藏",
                        tint = GlassSecondary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

