package app.fresence.web

import coil3.map.Mapper
import coil3.request.Options

class LocalArt(private val files: Map<String, String>, private val locate: (String) -> String) : Mapper<String, String> {
    override fun map(data: String, options: Options): String? = files[data]?.let(locate)
}
