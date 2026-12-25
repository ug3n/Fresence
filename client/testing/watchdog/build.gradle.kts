plugins {
    java
    id("fresence.base")
}

tasks.compileJava { options.release = 17 }

tasks.jar {
    manifest { attributes("Premain-Class" to "app.fresence.testwatchdog.TestWatchdog") }
}
