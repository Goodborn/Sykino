// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

@file:Suppress("unused")

package app.sykino.sys.time

import app.sykino.sys.NameStyle
import app.sykino.sys.dayName
import app.sykino.sys.monthName
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.yearMonth
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/*
 * Dates and times on every device (kotlinx-datetime), with the few java.time-style words Sykino's code was written
 * with (now(), plusDays, isBefore…), so the code reads as it did.
 */

fun LocalDate.Companion.now(): LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
fun LocalDateTime.Companion.now(): LocalDateTime = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
fun LocalTime.Companion.now(): LocalTime = LocalDateTime.now().time
fun YearMonth.Companion.now(): YearMonth = LocalDate.now().yearMonth
fun YearMonth.Companion.from(d: LocalDate): YearMonth = d.yearMonth
fun Instant.Companion.ofEpochMilli(ms: Long): Instant = fromEpochMilliseconds(ms)
val Instant.Companion.EPOCH: Instant get() = fromEpochMilliseconds(0)
fun LocalDate.Companion.ofEpochDay(day: Long): LocalDate = LocalDate.fromEpochDays(day.toInt())
fun ZoneSystemDefault(): TimeZone = TimeZone.currentSystemDefault()

fun Instant.toEpochMilli(): Long = toEpochMilliseconds()
fun Instant.isBefore(o: Instant): Boolean = this < o
fun Instant.isAfter(o: Instant): Boolean = this > o
fun Instant.plusSeconds(s: Long): Instant = this + s.seconds
fun Instant.minusSeconds(s: Long): Instant = this - s.seconds
fun Instant.plusMillis(ms: Long): Instant = this + ms.milliseconds
fun Instant.minusMillis(ms: Long): Instant = this - ms.milliseconds
/** The local date and time at [zone] (java.time's atZone, read with toLocalDate / toLocalTime). */
fun Instant.atZone(zone: TimeZone): LocalDateTime = toLocalDateTime(zone)

fun LocalDateTime.toLocalDate(): LocalDate = date
fun LocalDateTime.toLocalTime(): LocalTime = time
fun LocalDateTime.isBefore(o: LocalDateTime): Boolean = this < o
fun LocalDateTime.isAfter(o: LocalDateTime): Boolean = this > o
fun LocalDateTime.toInstantAt(zone: TimeZone): Instant = toInstant(zone)
fun LocalDateTime.plusDays(n: Long): LocalDateTime = LocalDateTime(date.plusDays(n), time)
fun LocalDateTime.plusSeconds(n: Long): LocalDateTime = toInstant(TimeZone.UTC).plusSeconds(n).toLocalDateTime(TimeZone.UTC)
val LocalDateTime.monthValue: Int get() = month.number

fun LocalDate.isBefore(o: LocalDate): Boolean = this < o
fun LocalDate.isAfter(o: LocalDate): Boolean = this > o
fun LocalDate.isEqual(o: LocalDate): Boolean = this == o
fun LocalDate.plusDays(n: Long): LocalDate = plus(n, DateTimeUnit.DAY)
fun LocalDate.plusDays(n: Int): LocalDate = plus(n, DateTimeUnit.DAY)
fun LocalDate.minusDays(n: Long): LocalDate = minus(n, DateTimeUnit.DAY)
fun LocalDate.minusDays(n: Int): LocalDate = minus(n, DateTimeUnit.DAY)
fun LocalDate.plusWeeks(n: Long): LocalDate = plus(n * 7, DateTimeUnit.DAY)
fun LocalDate.minusWeeks(n: Long): LocalDate = minus(n * 7, DateTimeUnit.DAY)
fun LocalDate.plusMonths(n: Long): LocalDate = plus(n, DateTimeUnit.MONTH)
fun LocalDate.minusMonths(n: Long): LocalDate = minus(n, DateTimeUnit.MONTH)
fun LocalDate.plusYears(n: Long): LocalDate = plus(n, DateTimeUnit.YEAR)
fun LocalDate.minusYears(n: Long): LocalDate = minus(n, DateTimeUnit.YEAR)
val LocalDate.monthValue: Int get() = month.number
val LocalDate.dayOfMonth: Int get() = day
fun LocalDate.lengthOfMonth(): Int = yearMonth.numberOfDays
fun LocalDate.withDayOfMonth(d: Int): LocalDate = LocalDate(year, month, d)
fun LocalDate.toEpochDay(): Long = toEpochDays().toLong()
/** The first moment of this day at [zone]. */
fun LocalDate.atStartOfDay(zone: TimeZone): Instant = atStartOfDayIn(zone)
fun LocalDate.daysBetween(o: LocalDate): Long = daysUntil(o).toLong()
fun LocalDate.atTime(hour: Int, minute: Int): LocalDateTime = LocalDateTime(this, LocalTime(hour, minute))

fun LocalTime.plusSeconds(s: Long): LocalTime {
    val day = 86_400L
    val t = ((toSecondOfDay() + s) % day + day) % day
    return LocalTime.fromSecondOfDay(t.toInt())
}
fun LocalTime.plusMinutes(m: Long): LocalTime = plusSeconds(m * 60)
fun LocalTime.isBefore(o: LocalTime): Boolean = this < o
fun LocalTime.isAfter(o: LocalTime): Boolean = this > o
fun LocalTime.withNano(@Suppress("UNUSED_PARAMETER") n: Int): LocalTime = LocalTime(hour, minute, second)

fun YearMonth.plusMonths(n: Long): YearMonth = plus(n, DateTimeUnit.MONTH)
fun YearMonth.minusMonths(n: Long): YearMonth = minus(n, DateTimeUnit.MONTH)
fun YearMonth.atDay(d: Int): LocalDate = LocalDate(year, month, d)
fun YearMonth.atEndOfMonth(): LocalDate = LocalDate(year, month, numberOfDays)
fun YearMonth.lengthOfMonth(): Int = numberOfDays
fun YearMonth.isBefore(o: YearMonth): Boolean = this < o
fun YearMonth.isAfter(o: YearMonth): Boolean = this > o
val YearMonth.monthValue: Int get() = month.number

val DayOfWeek.value: Int get() = isoDayNumber
fun DayOfWeek.plus(days: Long): DayOfWeek = DayOfWeek((((isoDayNumber - 1 + days) % 7 + 7) % 7 + 1).toInt())
fun DayOfWeek.minus(days: Long): DayOfWeek = plus(-days)
/** The day's name in [language] ("Monday", "Mon", "M"). */
fun DayOfWeek.getDisplayName(style: NameStyle, language: String): String = dayName(isoDayNumber, style, language)

val Month.value: Int get() = number
fun Month.getDisplayName(style: NameStyle, language: String, standalone: Boolean = false): String = monthName(number, style, language, standalone)
fun monthOf(n: Int): Month = Month(n)

/** (java.time's ZonedDateTime.toInstant, after [atStartOfDay] with a zone: already one.) */
fun Instant.toInstant(): Instant = this
val Instant.epochSecond: Long get() = epochSeconds
/** Midnight at the start of this day, no zone (java.time's atStartOfDay()). */
fun LocalDate.atStartOfDay(): LocalDateTime = LocalDateTime(this, LocalTime(0, 0))
/** A Jellyfin or *arr date ("…Z", "…+01:00", or no zone at all, read as UTC) as an instant; null when it isn't one. */
fun parseInstant(iso: String?): Instant? = iso?.takeIf { it.isNotBlank() }?.let {
    runCatching { Instant.parse(it) }.recoverCatching { _ -> Instant.parse(it + "Z") }.getOrNull()
}
