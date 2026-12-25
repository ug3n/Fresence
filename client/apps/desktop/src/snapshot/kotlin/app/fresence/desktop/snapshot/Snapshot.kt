package app.fresence.desktop.snapshot

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Snapshot(val spec: String)
