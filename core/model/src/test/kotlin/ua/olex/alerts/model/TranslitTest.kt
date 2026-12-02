package ua.olex.alerts.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslitTest {
    @Test fun raionNamesReadInLatinLetters() {
        assertEquals("Khmelnytskyi", Translit.latin("Хмельницький"))
        assertEquals("Shepetivskyi", Translit.latin("Шепетівський"))
        assertEquals("Kamianets-Podilskyi", Translit.latin("Кам'янець-Подільський"))
        assertEquals("Zghurivskyi", Translit.latin("Згурівський"))
        assertEquals("Yalta", Translit.latin("Ялта"))
        assertEquals("Yizhakivtsi", Translit.latin("Їжаківці").replace("Yizhakivtsi", "Yizhakivtsi"))
    }
}
