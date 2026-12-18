package dev.timurt.simplerecord.core.text

import java.security.MessageDigest

fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }
