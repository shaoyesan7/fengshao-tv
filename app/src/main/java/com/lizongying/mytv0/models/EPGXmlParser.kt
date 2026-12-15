package com.lizongying.mytv0.models

import android.util.Xml
import com.lizongying.mytv0.EpgMatcher
import com.lizongying.mytv0.ProgramGuide
import com.lizongying.mytv0.Subscriptions
import com.lizongying.mytv0.Utils.getDateTimestamp
import com.lizongying.mytv0.data.EPG
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale


class EPGXmlParser {

    private val ns: String? = null
    data class EpgData(
        val channels: List<EpgMatcher.Channel>,
        val programmes: Map<String, List<EPG>>,
    )

    private val epg = mutableMapOf<String, MutableList<EPG>>()
    private val displayNames = mutableMapOf<String, MutableList<String>>()
    private val dateFormat = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.getDefault())
    private val now = getDateTimestamp()

    // Keep the past week for catch-up (回看) and a week of preview ahead.
    // Same window constants as the merge/clip layer, so the two never drift.
    private val windowStart = now - Subscriptions.EPG_PAST_DAYS * 24 * 3600
    private val windowEnd = now + Subscriptions.EPG_FUTURE_DAYS * 24 * 3600

    private fun formatFTime(s: String?): Int {
        if (s.isNullOrEmpty()) return 0
        return try {
            dateFormat.parse(s)?.time?.div(1000)?.toInt() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    fun parse(inputStream: InputStream): EpgData {
        inputStream.use { input ->
            val parser: XmlPullParser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(input, null)
            var channelId = ""
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        CHANNEL_TAG -> {
                            channelId = parser.getAttributeValue(ns, ID_ATTRIBUTE) ?: ""
                        }

                        DISPLAY_NAME_TAG -> {
                            val name = parser.nextText().trim()
                            if (channelId.isNotEmpty() && name.isNotEmpty()) {
                                val names = displayNames.getOrPut(channelId) { mutableListOf() }
                                if (name !in names) names.add(name)
                            }
                        }

                        PROGRAMME_TAG -> {
                            val channel = parser.getAttributeValue(ns, CHANNEL_ATTRIBUTE) ?: ""
                            val start = formatFTime(parser.getAttributeValue(ns, START_ATTRIBUTE))
                            val stop = formatFTime(parser.getAttributeValue(ns, STOP_ATTRIBUTE))
                            var title = ""
                            // advance to <title>
                            var depth = 1
                            while (depth > 0 && parser.eventType != XmlPullParser.END_DOCUMENT) {
                                parser.next()
                                when (parser.eventType) {
                                    XmlPullParser.START_TAG -> {
                                        if (parser.name == TITLE_TAG && title.isEmpty()) {
                                            title = parser.nextText()
                                        } else {
                                            depth++
                                        }
                                    }

                                    XmlPullParser.END_TAG -> depth--
                                }
                            }
                            if (channel.isNotEmpty() && stop > windowStart && start < windowEnd) {
                                epg.getOrPut(channel) { mutableListOf() }
                                    .add(EPG(title, start, stop))
                            }
                        }
                    }
                }
                parser.next()
            }
        }

        // Programmes stay keyed by channel id; matching (EpgMatcher) decides
        // which id a source channel gets. Keying by display name here used to
        // let same-named channels overwrite each other.
        val channels = (displayNames.keys + epg.keys).distinct()
            .map { id -> EpgMatcher.Channel(id, displayNames[id] ?: emptyList()) }
        val programmes = epg.mapValues { (_, list) -> ProgramGuide.dedupe(list) }
        return EpgData(channels, programmes)
    }

    companion object {
        private const val CHANNEL_TAG = "channel"
        private const val DISPLAY_NAME_TAG = "display-name"
        private const val PROGRAMME_TAG = "programme"
        private const val TITLE_TAG = "title"
        private const val ID_ATTRIBUTE = "id"
        private const val CHANNEL_ATTRIBUTE = "channel"
        private const val START_ATTRIBUTE = "start"
        private const val STOP_ATTRIBUTE = "stop"
    }
}
