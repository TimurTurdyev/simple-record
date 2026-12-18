package dev.timurt.simplerecord.core.text

import android.telephony.PhoneNumberUtils
import java.util.Locale

fun formatPhone(number: String): String = PhoneNumberUtils.formatNumber(number, Locale.getDefault().country) ?: number

/** Contact name, else the formatted number, else [unknown] for a hidden number. */
fun displayName(number: String?, names: Map<String, String>, unknown: String): String =
    number?.let { names[it] ?: formatPhone(it) } ?: unknown
