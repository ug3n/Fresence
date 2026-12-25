package app.fresence.ui.onboarding.sample

// Stands in for the core's media directory: a file of the sample agent by name, its path, or null where the platform has no files.
expect suspend fun writeSampleFile(name: String, bytes: ByteArray): String?
