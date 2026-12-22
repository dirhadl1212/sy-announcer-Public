package kr.sy.announcer.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/** 연락처 이름 = 사장님 저장 방식 (차 이름이 숫자로 끝나면 한 칸 띄움) */
class CarNameTest {
    private fun name(snippet: String) = CarName.contactName(snippet, "12가3456")

    // 2026-12-22 사장님: '제네시스'로 뭉뚱그리지 말고 GV80·G80 처럼
    @Test fun 제네시스는_차이름까지() {
        assertEquals("GV80 3456", name("12가3456 제네시스 GV80 차량 정보"))
        assertEquals("G80 3456", name("12가3456 제네시스 G80 (RG3) 차량 정보"))
        assertEquals("G70 3456", name("12가3456 제네시스 더 뉴 G70 차량 정보"))
        assertEquals("GV70 3456", name("12가3456 제네시스 (GV70) 차량 정보"))
        assertEquals("EQ900 3456", name("12가3456 제네시스 EQ900 차량 정보"))
        assertEquals("GV80 3456", name("12가3456 GV80 차량 정보"))
    }

    @Test fun 옛_제네시스는_세대코드() {
        assertEquals("DH3456", name("12가3456 현대 제네시스 (DH) 차량 정보"))
        assertEquals("BH3456", name("12가3456 현대 제네시스 BH 차량 정보"))
    }

    @Test fun 숫자로_끝나면_한칸_띄움() {
        assertEquals("K3 3456", name("12가3456 기아 K3 차량 정보"))
        assertEquals("QM6 3456", name("12가3456 르노 QM6 차량 정보"))
        assertEquals("스파크3456", name("12가3456 쉐보레 스파크 차량 정보"))
        assertEquals("쏘렌토3456", name("12가3456 기아 쏘렌토 (MQ4) 차량 정보"))
    }
}
