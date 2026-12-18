package dev.timurt.simplerecord.library.labels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamRulesTest {
    @Test
    fun robocallFromUnknownNumberIsSpamWithReasons() {
        val v = SpamRules.judge("Здравствуйте! Вам предварительно одобрен кредит. Нажмите 1, чтобы узнать условия.", inContacts = false, callMs = 25_000)
        assertTrue(v.spam)
        assertEquals(listOf("предварительно одобрен", "нажмите 1"), v.reasons)
    }

    @Test
    fun contactIsNeverSpam() {
        assertFalse(SpamRules.judge("Тебе одобрен кредит? Нажмите 1, шучу.", inContacts = true, callMs = 20_000).spam)
    }

    @Test
    fun ordinaryCallFromUnknownNumberIsNotSpam() {
        val text = "Сергей, добрый день. Это Анна из сервисного центра. Ваш ноутбук готов, можете подъехать до восьми."
        assertFalse(SpamRules.judge(text, inContacts = false, callMs = 46_000).spam)
    }

    @Test
    fun oneWeakWordIsNotEnoughButSeveralAreOnAShortCall() {
        assertFalse(SpamRules.judge("Я из банка, по поводу вашей карты.", inContacts = false, callMs = 120_000).spam)
        assertTrue(SpamRules.judge("Акция в нашей клинике, скидка на консультация, всё бесплатно.", inContacts = false, callMs = 30_000).spam)
    }

    @Test
    fun oneStrongPhraseHidesButIsNotEnoughToDelete() {
        val bank = SpamRules.judge("Это служба безопасности банка, по вашей карте операция.", inContacts = false, callMs = 60_000)
        assertTrue(bank.spam)
        assertFalse(SpamRules.confident(bank.reasons))
        val robot = SpamRules.judge("Вам предварительно одобрен кредит. Нажмите 1.", inContacts = false, callMs = 20_000)
        assertTrue(SpamRules.confident(robot.reasons))
    }
}
