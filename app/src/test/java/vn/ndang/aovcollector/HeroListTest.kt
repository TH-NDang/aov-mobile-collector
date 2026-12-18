package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Test

class HeroListTest {
    @Test fun namesAreTakenOneALineOrSeveralOnALine() {
        assertEquals(listOf("Violet", "Murad", "Nakroth", "Lữ Bố"), HeroList.parse("Violet, Murad và Nakroth\nLữ Bố"))
        assertEquals(listOf("Tel'Annas", "Điêu Thuyền"), HeroList.parse("Tel'Annas; Điêu Thuyền;"))
    }

    @Test fun bulletsNumbersAndNotesAreLeftOut() {
        val notes = """
            Tướng điều chỉnh:
            1. Lữ Bố (tăng sức mạnh)
            - Violet: giảm sát thương chiêu 2
            • Nakroth – hồi chiêu nội tại
            Tăng sức mạnh: Điêu Thuyền
        """.trimIndent()
        assertEquals(listOf("Lữ Bố", "Violet", "Nakroth", "Điêu Thuyền"), HeroList.parse(notes))
    }

    @Test fun theSpellingKeptFromEarlierRunsIsUsedAndRepeatsTakenOnce() {
        val known = listOf("Ngộ Không", "Tel'Annas", "Violet")
        assertEquals(listOf("Ngộ Không", "Tel'Annas", "Violet"), HeroList.parse("ngo khong, telannas, Violet, Violt, violet", known))
    }

    @Test fun proseIsNotAName() {
        assertEquals(emptyList<String>(), HeroList.parse("Các tướng được điều chỉnh trong bản này gồm những tướng sau"))
        assertEquals(listOf("Murad"), HeroList.parse("tăng sát thương cơ bản\nMurad"))
    }
}
