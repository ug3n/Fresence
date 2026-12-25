package app.fresence.mls

import com.sun.jna.NativeLibrary

fun setKeyPackageLifetimeForTests(seconds: ULong) {
    NativeLibrary.getInstance("fresence_mls")
        .getFunction("fresence_mls_test_set_key_package_lifetime")
        .invokeVoid(arrayOf(seconds.toLong()))
}
