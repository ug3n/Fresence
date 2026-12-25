package app.fresence.ui.feedback

import java.io.InputStream
import java.util.Properties

class FirebaseValues(val appId: String, val projectId: String, val apiKey: String, val senderId: String)

class BuildValues(private val values: Map<String, String>) {
    val sentryDsn: String? get() = value("FRESENCE_SENTRY_DSN")

    val firebase: FirebaseValues?
        get() {
            val appId = value("FRESENCE_FIREBASE_APP_ID") ?: return null
            val projectId = value("FRESENCE_FIREBASE_PROJECT_ID") ?: return null
            val apiKey = value("FRESENCE_FIREBASE_API_KEY") ?: return null
            val senderId = value("FRESENCE_FIREBASE_SENDER_ID") ?: return null
            return FirebaseValues(appId, projectId, apiKey, senderId)
        }

    private fun value(name: String): String? = values[name]?.takeIf { it.isNotBlank() }

    companion object {
        const val RESOURCE = "fresence-build.properties"

        fun parse(stream: InputStream?): BuildValues {
            val properties = Properties()
            stream?.use { properties.load(it) }
            return BuildValues(properties.stringPropertyNames().associateWith { properties.getProperty(it) })
        }

        fun load(): BuildValues = parse(BuildValues::class.java.classLoader?.getResourceAsStream(RESOURCE))
    }
}
