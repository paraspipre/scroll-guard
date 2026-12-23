package com.paras.scrollguard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale

class Person(val name: String, val number: String)

/** Looks up names in the phone's contacts. Reads only, keeps nothing. */
object People {
    fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun everyone(context: Context): List<Person> {
        val people = ArrayList<Person>()
        context.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
            while (c.moveToNext()) { val name = c.getString(0); val number = c.getString(1); if (!name.isNullOrBlank() && !number.isNullOrBlank()) people += Person(name, number) }
        }
        return people
    }

    fun find(context: Context, spoken: String, sounds: Boolean = true): List<Person> = if (allowed(context)) match(spoken, everyone(context), sounds) else emptyList()

    fun names(context: Context): List<String> = if (allowed(context)) runCatching { everyone(context).map { it.name }.distinct() }.getOrDefault(emptyList()) else emptyList()

    /** The three names that sound closest, if they are at least a little alike. */
    fun nearest(context: Context, spoken: String): List<Person> = if (allowed(context)) nearest(spoken, everyone(context)) else emptyList()
    fun nearest(spoken: String, people: List<Person>): List<Person> {
        val w = Hands.squash(spoken)
        if (w.length < 3) return emptyList()
        return people.map { p -> Hands.squash(p.name).let { n -> p to (n.split(' ') + n).minOf { Assistant.distance(it, w) } } }
            .filter { it.second <= (w.length + 1) / 2 && it.second < w.length - 1 }.sortedBy { it.second }.map { it.first }.distinctBy { it.name.lowercase() }.take(3)
    }

    /** Exact names win over a first name, and a first name wins over a similar sounding one. */
    fun match(spoken: String, people: List<Person>, sounds: Boolean = true): List<Person> {
        val w = Hands.squash(spoken)
        if (w.length < 2) return emptyList()
        val named = people.map { it to Hands.squash(it.name) }
        val hits = named.filter { it.second == w }.ifEmpty { named.filter { " $w " in " ${it.second} " } }.ifEmpty {
            if (!sounds || w.length < 4) emptyList() else {
                fun off(name: String) = (name.split(' ') + name).minOf { Assistant.distance(it, w) }
                named.map { Triple(it.first, it.second, off(it.second)) }.filter { it.third <= maxOf(1, w.length / 5) }.let { near -> near.filter { it.third == near.minOf { n -> n.third } } }.map { it.first to it.second }
            }
        }
        return hits.map { it.first }.distinctBy { it.name.lowercase() to it.number.filter(Char::isDigit).takeLast(10) }.take(6)
    }

    /** With country code and digits only, as WhatsApp wants it. */
    fun international(context: Context, number: String): String {
        val phone = context.getSystemService(TelephonyManager::class.java)
        // The first country where this is a valid number: the SIM's, the network's, the phone's language, then India.
        val countries = listOf(phone?.simCountryIso, phone?.networkCountryIso, Locale.getDefault().country, "IN").filterNot { it.isNullOrEmpty() }.map { it!!.uppercase() }
        return (countries.firstNotNullOfOrNull { PhoneNumberUtils.formatNumberToE164(number, it) } ?: number).filter(Char::isDigit)
    }
}
