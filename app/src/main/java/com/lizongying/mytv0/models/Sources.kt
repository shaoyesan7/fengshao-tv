package com.lizongying.mytv0.models

import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.lizongying.mytv0.SP
import com.lizongying.mytv0.data.Source

/**
 * Subscription list backing store (multi-subscription). Persisted via
 * SP.subscriptions; the legacy single configUrl is migrated in as the
 * first enabled entry by SP. `checked` mirrors `enabled` for the
 * existing list UI (tick = this subscription is on).
 */
class Sources {
    var version = 0

    private val _removed = MutableLiveData<Pair<Int, Int>>()
    val removed: LiveData<Pair<Int, Int>>
        get() = _removed

    private val _added = MutableLiveData<Pair<Int, Int>>()
    val added: LiveData<Pair<Int, Int>>
        get() = _added

    private val _changed = MutableLiveData<Int>()
    val changed: LiveData<Int>
        get() = _changed

    private val _sources = MutableLiveData<List<Source>>()
    val sources: LiveData<List<Source>>
        get() = _sources
    val sourcesValue: List<Source>
        get() = _sources.value ?: emptyList()

    private val _checked = MutableLiveData<Int>()
    val checked: LiveData<Int>
        get() = _checked
    val checkedValue: Int
        get() = _checked.value ?: DEFAULT_CHECKED

    fun setChecked(position: Int) {
        _checked.value = position
    }

    private fun persist() {
        SP.subscriptions = sourcesValue
        _changed.value = version
        version++
    }

    private fun syncChecked() {
        sourcesValue.forEach { it.checked = it.enabled }
    }

    fun addSource(source: Source): Boolean {
        val uri = source.uri.trim()
        if (uri.isEmpty()) return false
        if (sourcesValue.any { it.uri.trim() == uri }) {
            // Already subscribed: just make sure it is enabled.
            val idx = sourcesValue.indexOfFirst { it.uri.trim() == uri }
            if (!sourcesValue[idx].enabled) setEnabled(idx, true)
            return false
        }
        _sources.value = sourcesValue + source.copy(uri = uri, enabled = true)
        syncChecked()
        persist()
        _added.value = Pair(sourcesValue.lastIndex, version)
        return true
    }

    fun removeSource(id: String): Boolean {
        val index = sourcesValue.indexOfFirst { it.id == id }
        if (index == -1) {
            Log.i(TAG, "sourceId is not exists")
            return false
        }
        _sources.value = sourcesValue.toMutableList().apply { removeAt(index) }
        persist()
        _removed.value = Pair(index, version)
        return true
    }

    fun removeAt(position: Int): Boolean {
        val id = getSource(position)?.id ?: return false
        return removeSource(id)
    }

    /** Toggle one subscription on/off; returns the new state or null. */
    fun toggleEnabled(position: Int): Boolean? {
        val source = getSource(position) ?: return null
        return setEnabled(position, !source.enabled)
    }

    fun setEnabled(position: Int, enabled: Boolean): Boolean {
        val source = getSource(position) ?: return false
        if (source.enabled == enabled) return enabled
        _sources.value = sourcesValue.mapIndexed { i, s ->
            if (i == position) s.copy(enabled = enabled) else s
        }
        syncChecked()
        persist()
        return enabled
    }

    fun setSourceChecked(position: Int, checked: Boolean): Boolean {
        val before = getSource(position)?.checked
        if (before == checked) return false
        getSource(position)?.checked = checked
        return true
    }

    fun getSource(idx: Int): Source? =
        if (idx < 0 || idx >= size()) null else sourcesValue[idx]

    fun init() {
        _sources.value = SP.subscriptions
        syncChecked()
        _checked.value = sourcesValue.indexOfFirst { it.enabled }
        _changed.value = version
        version++
    }

    init {
        init()
    }

    fun size(): Int = sourcesValue.size

    companion object {
        const val TAG = "Sources"
        const val DEFAULT_CHECKED = -1
    }
}
