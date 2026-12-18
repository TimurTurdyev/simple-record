package dev.timurt.simplerecord.core.text

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptSearchTest {
    @Test
    fun aTextIsFoundWhereItWasSaidInAnyFormOfTheWords() {
        val said = listOf(
            "Привет, слышно меня?", "Да, слышно хорошо.", "Сначала про отпуск в августе, как съездили?",
            "Отлично, море тёплое, дети довольны.", "Здорово. Теперь по работе.", "Счёт за ремонт выставит Василий до пятницы.",
            "Хорошо, жду счёт.", "И ещё: мы решили, что диван остаётся в гостиной.", "Договорились, оставляем.", "Всё, пока.",
        )
        val talk = said.mapIndexed { i, t -> TranscriptSearch.Piece(i * 10_000L, i * 10_000L + 5_000, if (i % 2 == 0) "я" else "собеседник", t) }
        val (bill, sofa, none) = TranscriptSearch.find(listOf("Василий выставит счёт за ремонт", "диван оставили в гостиной", "xyz"), talk)
        // A window of three replies starts at most two replies before the words.
        assertTrue(bill in 30_000L..50_000L)
        assertTrue(sofa in 50_000L..70_000L)
        assertNull(none)
    }

    @Test
    fun insideALongMonologueThePlaceIsTheWordsNotTheStartOfTheReply() {
        val said = listOf(
            "Сначала про погоду, у нас третий день дождь.", "Потом звонил Паша насчёт отчёта за квартал.",
            "Бухгалтерия просит акты до среды.", "Новый сотрудник пока осваивается.", "Сервер ночью перезагружали, всё поднялось.",
            "В столовой поменяли меню.", "Кофемашину так и не починили.", "Отпуск у меня в декабре.", "Ключи от склада у охраны.",
            "Олег завтра приедет на дачу проверять насос.", "Вечером созвонимся ещё раз.", "Ну всё, пока.",
        )
        // No pause over a second: three minutes are one reply.
        val talk = said.mapIndexed { i, t -> TranscriptSearch.Piece(i * 15_000L, i * 15_000L + 14_500, "собеседник", t) }
        val at = TranscriptSearch.find(listOf("Олег завтра на даче проверит насос"), talk).single()
        assertTrue(at != null && at in 105_000L..135_000L)
    }
}
