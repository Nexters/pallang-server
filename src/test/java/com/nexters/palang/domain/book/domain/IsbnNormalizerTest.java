package com.nexters.palang.domain.book.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class IsbnNormalizerTest {

    @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
    @DisplayName("책에 적힌 표기가 섞여 있어도 ISBN만 골라낸다 (13자리 우선)")
    @CsvSource(delimiter = '|', value = {
            "9788949701219|9788949701219",
            "978-89-497-0121-9|9788949701219",
            // 뒤표지 바코드의 부가기호까지 입력 (#235 문의 유력 케이스, 23자)
            "978-89-497-0121-9 03840|9788949701219",
            "9788949701219 03840|9788949701219",
            // 판권면 표기
            "ISBN 978-89-497-0121-9|9788949701219",
            "ISBN-13: 978-89-497-0121-9|9788949701219",
            "isbn9788949701219|9788949701219",
            // ISBN10과 ISBN13을 함께 입력 (카카오 원본 형식)
            "8949701216 9788949701219|9788949701219",
            // 숫자 묶음 사이를 공백으로 띄운 경우
            "978 89 497 0121 9|9788949701219",
            // 10자리만 있는 경우 (마지막 X 허용, 소문자 x 포함)
            "89-497-0121-6|8949701216",
            "0-306-40615-x|030640615X",
            // 카카오가 주는 978/979 외 13자리 값도 그대로 둔다
            "4808949701219|4808949701219",
            // 전각 하이픈·앞뒤 공백
            "'  978–89–497–0121–9  '|9788949701219",
    })
    void normalize(String raw, String expected) {
        assertThat(IsbnNormalizer.normalize(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @DisplayName("ISBN으로 인식할 수 없는 값은 null을 돌려준다 (등록은 막지 않는다)")
    @ValueSource(strings = {"없음", "12345", "isbn", "9788949701219X", "97889497012190384", "-"})
    void normalizeReturnsNullWhenNotIsbn(String raw) {
        assertThat(IsbnNormalizer.normalize(raw)).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("비어 있으면 null을 돌려준다")
    void normalizeReturnsNullWhenBlank(String raw) {
        assertThat(IsbnNormalizer.normalize(raw)).isNull();
    }

    @Test
    @DisplayName("Book을 만들 때와 관리자가 수정할 때 모두 ISBN을 정리해서 저장한다")
    void bookStoresNormalizedIsbn() {
        Book book = Book.builder().title("오리엔트 특급 살인").author("애거사 크리스티").publisher("동서문화사")
                .pageCount(305).isbn("978-89-497-0121-9 03840").build();
        assertThat(book.getIsbn()).isEqualTo("9788949701219");

        book.update("오리엔트 특급 살인", "애거사 크리스티", "동서문화사", 305, "ISBN 89-497-0121-6", null);
        assertThat(book.getIsbn()).isEqualTo("8949701216");

        book.update("오리엔트 특급 살인", "애거사 크리스티", "동서문화사", 305, "모름", null);
        assertThat(book.getIsbn()).isNull();
    }
}
