package com.nexters.palang.domain.book.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexters.palang.domain.book.domain.Book;
import com.nexters.palang.domain.book.domain.BookSource;
import com.nexters.palang.global.config.JpaAuditingConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

// #235 회귀 테스트: isbn 컬럼(varchar(20))보다 긴 입력이 들어와도 저장이 실패하지 않아야 한다.
@DataJpaTest
@Import(JpaAuditingConfig.class)
class BookIsbnPersistenceTest {

    @Autowired
    private TestEntityManager entityManager;

    @Test
    @DisplayName("ISBN 칸에 20자를 넘는 값이 들어와도 책이 저장된다")
    void savesBookWhenIsbnInputIsLongerThanColumn() {
        Book book = Book.builder()
                .title("오리엔트 특급 살인").author("애거사 크리스티").publisher("동서문화사").pageCount(305)
                .isbn("ISBN 978-89-497-0121-9 03840")
                .source(BookSource.MANUAL)
                .build();

        Book saved = entityManager.persistFlushFind(book);

        assertThat(saved.getIsbn()).isEqualTo("9788949701219");
    }
}
