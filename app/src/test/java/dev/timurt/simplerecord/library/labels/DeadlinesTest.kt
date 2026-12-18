package dev.timurt.simplerecord.library.labels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class DeadlinesTest {
    // Monday morning.
    private val now = LocalDateTime.parse("2026-10-19T10:00")
    private fun at(line: String) = Deadlines.parse(line, now)?.let { it.date to it.time }

    @Test
    fun daysAndHours() {
        assertEquals(LocalDate.parse("2026-10-20") to null, at("Перезвоню завтра, договорились."))
        assertEquals(LocalDate.parse("2026-10-23") to LocalTime.of(18, 0), at("Давай в пятницу в шесть вечера."))
        assertEquals(LocalDate.parse("2026-10-19") to LocalTime.of(20, 0), at("До восьми вечера можете подъехать на Садовую, дом 15."))
        assertEquals(LocalDate.parse("2026-10-22") to null, at("Через три дня привезут деталь."))
        assertEquals(LocalDate.parse("2026-11-15") to null, at("Оплатить до 15 ноября."))
        assertEquals(LocalDate.parse("2026-10-19") to LocalTime.of(18, 30), at("Буду к 18:30."))
    }

    @Test
    fun anHourAlreadyPastMeansTomorrow() {
        assertEquals(LocalDate.parse("2026-10-20") to LocalTime.of(9, 0), at("Созвонимся в 9 утра."))
    }

    @Test
    fun plainNumbersAreNotTimes() {
        assertNull(at("Номер заказа 512, дом 15."))
        assertNull(at("Пройдите в 2 кабинет."))
        assertNull(at("Сейчас посмотрю и потом скажу."))
        assertNull(at("А до скольки вы сегодня работаете?"))
    }

    @Test
    fun atNightTomorrowIsTheComingMorning() {
        val night = LocalDateTime.parse("2026-10-22T01:14")
        assertEquals(LocalDate.parse("2026-10-22"), Deadlines.parse("Давай договоримся о встрече завтра.", night)?.date)
        assertEquals(LocalDate.parse("2026-10-23"), Deadlines.parse("Давай в пятницу.", night)?.date)
    }

    @Test
    fun oneArrangementAcrossDialogLines() {
        val night = LocalDateTime.parse("2026-10-22T01:14")
        val lines = listOf(
            "Договорились? Давай договоримся о встрече завтра.",
            "Погоди, запишу.",
            "Давай договоримся ты завтра",
            "в 9:00 утра",
            "с меня пирог.",
            "Пусть тебе напоминание придет утром в 9:00 утра.",
        )
        val found = Deadlines.find(lines, night)
        assertEquals(listOf(LocalDateTime.parse("2026-10-22T09:00")), found.map { it.at })
        assertEquals("Давай договоримся ты завтра в 9:00 утра", found.single().phrase)
    }

    @Test
    fun theAnswerPicksTheDayOfAnEitherOrQuestion() {
        val noon = LocalDateTime.parse("2026-10-22T13:00")
        val found = Deadlines.find(listOf("Слушай, сегодня ты мне полку повесишь или завтра?", "Да, сегодня надо же."), noon)
        assertEquals(listOf(LocalDate.parse("2026-10-22")), found.map { it.date })
    }

    @Test
    fun tomorrowOrTheDayAfterMeansTomorrowAndThePastIsNoDeadline() {
        val noon = LocalDateTime.parse("2026-10-22T12:11")
        assertEquals(LocalDate.parse("2026-10-23"), Deadlines.parse("Давай завтра-послезавтра краску возьмём.", noon)?.date)
        assertNull(Deadlines.parse("Я сегодня встал в 9:00 утра, представляешь?", noon))
        assertNull(Deadlines.parse("Мне позавчера сосед рассказал.", noon))
    }
}
