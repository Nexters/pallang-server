package com.nexters.palang.domain.book.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.nexters.palang.domain.book.domain.Book;
import com.nexters.palang.domain.book.domain.BookSource;
import com.nexters.palang.domain.book.domain.SampleLibraryBook;
import com.nexters.palang.domain.book.infrastructure.KakaoBookApiClient;
import com.nexters.palang.domain.book.infrastructure.ExternalBookSearchResult;
import com.nexters.palang.domain.book.domain.ReadingStatus;
import com.nexters.palang.domain.book.domain.UserBookStatus;
import com.nexters.palang.domain.book.infrastructure.BookQueryRepository;
import com.nexters.palang.domain.book.infrastructure.BookRepository;
import com.nexters.palang.domain.book.infrastructure.UserBookStatusRepository;
import com.nexters.palang.domain.book.common.error.BookException;
import com.nexters.palang.domain.book.presentation.dto.CreateBookRequest;
import java.util.Optional;
import com.nexters.palang.global.storage.FileStorageService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class BookServiceTest {

    @Mock
    private BookRepository bookRepository;

    @Mock
    private BookQueryRepository bookQueryRepository;

    @Mock
    private UserBookStatusRepository userBookStatusRepository;

    @Mock
    private KakaoBookApiClient kakaoBookApiClient;

    @Mock
    private FileStorageService fileStorageService;

    private BookService bookService;

    @BeforeEach
    void setUp() {
        bookService = new BookService(
                bookRepository, bookQueryRepository, userBookStatusRepository, kakaoBookApiClient, fileStorageService);
    }

    private Book book(Long id, String title) {
        Book book = Book.builder()
                .title(title)
                .author("작가")
                .publisher("출판사")
                .pageCount(300)
                .build();
        ReflectionTestUtils.setField(book, "id", id);
        return book;
    }

    // fromId..toId(포함) 범위의 더미 DB 검색 결과를 생성한다. id별로 isbn도 다르게 채워서 dedup에
    // 우연히 걸리지 않게 한다.
    private List<BookSearchProjection> dbBooks(int fromId, int toId) {
        List<BookSearchProjection> books = new ArrayList<>();
        for (int id = fromId; id <= toId; id++) {
            books.add(new BookSearchProjection(
                    (long) id, "책" + id, "작가", "출판사", 300, "isbn-db-" + id, "cover-" + id,
                    BookSource.MANUAL, 0, id, 0));
        }
        return books;
    }

    // fromId..toId(포함) 범위의 더미 외부 검색 검색 결과를 생성한다.
    private List<ExternalBookResult> externalBooks(int fromId, int toId) {
        List<ExternalBookResult> books = new ArrayList<>();
        for (int id = fromId; id <= toId; id++) {
            books.add(new ExternalBookResult("책" + id, "작가", "출판사", "isbn-external-" + id, "cover-" + id));
        }
        return books;
    }

    @Test
    @DisplayName("검색어 앞뒤 공백은 제거하고 외부 검색을 호출한다")
    void searchBooksTrimsKeyword() {
        Pageable pageable = PageRequest.of(0, 20);
        given(bookQueryRepository.countByTitle("제목")).willReturn(0L);
        given(kakaoBookApiClient.searchAll("제목")).willReturn(ExternalBookSearchResult.empty());

        bookService.searchBooks("  제목  ", pageable);

        verify(kakaoBookApiClient).searchAll("제목");
    }

    @Test
    @DisplayName("검색어가 2글자 미만이면 외부 검색/DB 모두 조회하지 않고 빈 결과를 반환한다")
    void searchBooksReturnsEmptyWhenKeywordTooShort() {
        Pageable pageable = PageRequest.of(0, 20);

        Page<BookSearchProjection> results = bookService.searchBooks("책", pageable);

        assertThat(results.getContent()).isEmpty();
        verifyNoInteractions(kakaoBookApiClient, bookQueryRepository);
    }

    @Test
    @DisplayName("DB 매칭 도서를 앞쪽 slot에 채우고, 나머지 slot을 외부 검색 결과로 채운다")
    void searchBooksFillsDbSlotsFirstThenExternal() {
        Pageable pageable = PageRequest.of(0, 20);
        BookSearchProjection dbBook = new BookSearchProjection(
                1L, "프랑켄슈타인", "메리 셸리", "민음사", 300, "isbn-db", "cover-db", BookSource.MANUAL, 3, 5, 3);
        ExternalBookResult externalBook = new ExternalBookResult(
                "프랑켄슈타인", "메리 셸리", "문학동네", "isbn-external", "cover-external");
        given(bookQueryRepository.countByTitle("프랑켄슈타인")).willReturn(1L);
        given(bookQueryRepository.searchByTitle("프랑켄슈타인", BookSearchSort.OPINION, 0L, 1))
                .willReturn(List.of(dbBook));
        given(kakaoBookApiClient.searchAll("프랑켄슈타인"))
                .willReturn(new ExternalBookSearchResult(List.of(externalBook), 1));

        Page<BookSearchProjection> results = bookService.searchBooks("프랑켄슈타인", pageable);

        assertThat(results.getContent()).hasSize(2);
        assertThat(results.getContent().get(0).bookId()).isEqualTo(1L);
        assertThat(results.getContent().get(1).bookId()).isNull();
        assertThat(results.getContent().get(1).source()).isNull();
        assertThat(results.getTotalElements()).isEqualTo(2);
    }

    @Test
    @DisplayName("ISBN이 같은 도서가 DB와 외부 검색 양쪽에 있으면 DB에 등록된 도서만 남기고 외부 검색 쪽은 제외한다")
    void searchBooksDropsExternalDuplicateWhenIsbnMatchesRegisteredBook() {
        Pageable pageable = PageRequest.of(0, 20);
        BookSearchProjection dbBook = new BookSearchProjection(
                1L, "프랑켄슈타인", "메리 셸리", "민음사", 300, "isbn-1234", "cover-db", BookSource.MANUAL, 3, 5, 3);
        ExternalBookResult duplicateExternalBook = new ExternalBookResult(
                "프랑켄슈타인", "메리 셸리", "민음사", "isbn-1234", "cover-external");
        ExternalBookResult otherExternalBook = new ExternalBookResult(
                "프랑켄슈타인", "메리 셸리", "문학동네", "isbn-5678", "cover-external-2");
        given(bookQueryRepository.countByTitle("프랑켄슈타인")).willReturn(1L);
        given(bookQueryRepository.searchByTitle("프랑켄슈타인", BookSearchSort.OPINION, 0L, 1))
                .willReturn(List.of(dbBook));
        given(bookQueryRepository.findIsbnsByTitle("프랑켄슈타인")).willReturn(List.of("isbn-1234"));
        given(kakaoBookApiClient.searchAll("프랑켄슈타인")).willReturn(
                new ExternalBookSearchResult(List.of(duplicateExternalBook, otherExternalBook), 2));

        Page<BookSearchProjection> results = bookService.searchBooks("프랑켄슈타인", pageable);

        assertThat(results.getContent()).extracting(BookSearchProjection::isbn)
                .containsExactly("isbn-1234", "isbn-5678");
        assertThat(results.getContent()).extracting(BookSearchProjection::bookId)
                .containsExactly(1L, null);
    }

    @Test
    @DisplayName("외부 검색 배치 안에서 중복이 걸러져도, dedup을 먼저 적용한 뒤 skip/limit하므로 페이지가 짧아지지 않는다")
    void searchBooksDedupDoesNotShortenPageWhenEnoughRealItemsExist() {
        Pageable pageable = PageRequest.of(0, 3);
        // 외부 검색 5건 중 2건이 이미 등록된 도서와 중복이어도, 남는 3건으로 요청한 size(3)를 채울 수 있다.
        ExternalBookResult dup1 = new ExternalBookResult("책들", "작가", "출판사", "isbn-dup-1", "cover");
        ExternalBookResult real1 = new ExternalBookResult("책들", "작가", "출판사", "isbn-real-1", "cover");
        ExternalBookResult dup2 = new ExternalBookResult("책들", "작가", "출판사", "isbn-dup-2", "cover");
        ExternalBookResult real2 = new ExternalBookResult("책들", "작가", "출판사", "isbn-real-2", "cover");
        ExternalBookResult real3 = new ExternalBookResult("책들", "작가", "출판사", "isbn-real-3", "cover");
        given(bookQueryRepository.countByTitle("책들")).willReturn(0L);
        given(bookQueryRepository.findIsbnsByTitle("책들")).willReturn(List.of("isbn-dup-1", "isbn-dup-2"));
        given(kakaoBookApiClient.searchAll("책들")).willReturn(
                new ExternalBookSearchResult(List.of(dup1, real1, dup2, real2, real3), 5));

        Page<BookSearchProjection> results = bookService.searchBooks("책들", pageable);

        assertThat(results.getContent()).extracting(BookSearchProjection::isbn)
                .containsExactly("isbn-real-1", "isbn-real-2", "isbn-real-3");
    }

    @Test
    @DisplayName("DB 매칭이 페이지 크기보다 많으면 다음 페이지에서 이어지는 DB 도서를 보여주고, 같은 도서가 중복 노출되지 않는다")
    void searchBooksPaginatesAcrossDbOverflowIntoNextPage() {
        // DB 매칭 25건, size 20 → 1페이지는 DB로 꽉 차서 외부 검색 slot이 0개, 2페이지는 DB 나머지
        // 5건(21~25번) + 외부 검색 1건으로 채워진다.
        List<BookSearchProjection> firstPageDbBooks = dbBooks(1, 20);
        List<BookSearchProjection> secondPageDbBooks = dbBooks(21, 25);
        ExternalBookResult externalBook = new ExternalBookResult("책모음", "작가", "출판사", "isbn-a", "cover-a");
        given(bookQueryRepository.countByTitle("책모음")).willReturn(25L);
        given(bookQueryRepository.searchByTitle("책모음", BookSearchSort.OPINION, 0L, 20))
                .willReturn(firstPageDbBooks);
        given(bookQueryRepository.searchByTitle("책모음", BookSearchSort.OPINION, 20L, 5))
                .willReturn(secondPageDbBooks);
        given(kakaoBookApiClient.searchAll("책모음")).willReturn(new ExternalBookSearchResult(List.of(externalBook), 7));

        Page<BookSearchProjection> firstPage = bookService.searchBooks("책모음", PageRequest.of(0, 20));
        Page<BookSearchProjection> secondPage = bookService.searchBooks("책모음", PageRequest.of(1, 20));

        assertThat(firstPage.getContent()).isEqualTo(firstPageDbBooks);

        assertThat(secondPage.getContent()).hasSize(6); // DB 5건 + 외부 검색 1건
        assertThat(secondPage.getContent().subList(0, 5)).isEqualTo(secondPageDbBooks);
        assertThat(secondPage.getContent().get(5).bookId()).isNull();

        // 1페이지에서 이미 보여준 DB 도서(1~20번)가 2페이지에 다시 나오지 않는다.
        List<Long> firstPageIds = firstPage.getContent().stream().map(BookSearchProjection::bookId).toList();
        assertThat(secondPage.getContent()).extracting(BookSearchProjection::bookId)
                .doesNotContainAnyElementsOf(firstPageIds);
    }

    @Test
    @DisplayName("DB 매칭이 1페이지 안에서 끝나면 2페이지부터는 외부 검색 결과만 채우고, DB total만큼 외부 검색 쪽을 건너뛴다")
    void searchBooksReturnsExternalOnlyWhenDbFitsInFirstPage() {
        Pageable pageable = PageRequest.of(1, 20);
        ExternalBookResult duplicateExternalBook = new ExternalBookResult("제목", "작가", "출판사", "isbn-dup", "cover");
        ExternalBookResult newExternalBook = new ExternalBookResult("제목", "작가", "출판사2", "isbn-new", "cover2");
        // 1페이지(offset 0~19)에서 이미 노출됐어야 할 외부 검색 15건(20 - dbTotal 5) 뒤에 중복/신규 도서가 이어진다.
        List<ExternalBookResult> externalItems = new ArrayList<>(externalBooks(1, 15));
        externalItems.add(duplicateExternalBook);
        externalItems.add(newExternalBook);
        given(bookQueryRepository.countByTitle("제목")).willReturn(5L);
        given(bookQueryRepository.findIsbnsByTitle("제목")).willReturn(List.of("isbn-dup"));
        given(kakaoBookApiClient.searchAll("제목")).willReturn(new ExternalBookSearchResult(externalItems, 21));

        Page<BookSearchProjection> results = bookService.searchBooks("제목", pageable);

        assertThat(results.getContent()).extracting(BookSearchProjection::isbn).containsExactly("isbn-new");
        verify(bookQueryRepository, never()).searchByTitle(anyString(), any(BookSearchSort.class), anyLong(), anyInt());
    }

    @Test
    @DisplayName("키워드로 내부 도서를 검색하면 QueryRepository 결과를 그대로 반환한다")
    void searchInternalBooks() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<BookSearchProjection> expected = new PageImpl<>(
                List.of(new BookSearchProjection(
                        1L, "프랑켄슈타인", "작가", "출판사", 300, "isbn", "cover", BookSource.MANUAL, 5, 10, 5)),
                pageable, 1);
        given(bookQueryRepository.searchByTitle("프랑", BookSearchSort.RECENT, pageable)).willReturn(expected);

        Page<BookSearchProjection> results = bookService.searchInternalBooks("프랑", BookSearchSort.RECENT, pageable);

        assertThat(results).isEqualTo(expected);
    }

    @Test
    @DisplayName("표지 이미지 없이 도서를 직접 등록하면 출처가 MANUAL이고 coverImageUrl은 null이다")
    void createBook() {
        CreateBookRequest request = new CreateBookRequest("제목", "작가", "출판사", 300, "isbn");
        given(bookRepository.save(any(Book.class))).willAnswer(invocation -> invocation.getArgument(0));

        Book created = bookService.createBook(request, null);

        ArgumentCaptor<Book> captor = ArgumentCaptor.forClass(Book.class);
        verify(bookRepository).save(captor.capture());
        assertThat(captor.getValue().getSource()).isEqualTo(BookSource.MANUAL);
        assertThat(created.getTitle()).isEqualTo("제목");
        assertThat(created.getCoverImageUrl()).isNull();
    }

    @Test
    @DisplayName("ISBN 칸에 부가기호까지 들어와도 등록되고, ISBN 13자리만 저장한다 (#235)")
    void createBookNormalizesLongIsbn() {
        CreateBookRequest request = new CreateBookRequest(
                "오리엔트 특급 살인", "애거사 크리스티", "동서문화사", 305, "978-89-497-0121-9 03840");
        given(bookRepository.save(any(Book.class))).willAnswer(invocation -> invocation.getArgument(0));

        Book created = bookService.createBook(request, null);

        assertThat(created.getIsbn()).isEqualTo("9788949701219");
    }

    @Test
    @DisplayName("ISBN으로 인식할 수 없는 값이면 ISBN만 비우고 등록한다 (#235)")
    void createBookDropsUnrecognizedIsbn() {
        CreateBookRequest request = new CreateBookRequest(
                "오리엔트 특급 살인", "애거사 크리스티", "동서문화사", 305, "뒤표지에 없음 확인 필요");
        given(bookRepository.save(any(Book.class))).willAnswer(invocation -> invocation.getArgument(0));

        Book created = bookService.createBook(request, null);

        assertThat(created.getTitle()).isEqualTo("오리엔트 특급 살인");
        assertThat(created.getIsbn()).isNull();
    }

    @Test
    @DisplayName("표지 이미지를 함께 등록하면 저장소에 업로드하고 반환된 URL을 coverImageUrl로 저장한다")
    void createBookWithCoverImage() {
        CreateBookRequest request = new CreateBookRequest("제목", "작가", "출판사", 300, "isbn");
        MockMultipartFile coverImage = new MockMultipartFile("coverImage", "cover.jpg", "image/jpeg", "data".getBytes());
        given(fileStorageService.store(coverImage, "book-covers")).willReturn("https://storage.example.com/book-covers/uuid.jpg");
        given(bookRepository.save(any(Book.class))).willAnswer(invocation -> invocation.getArgument(0));

        Book created = bookService.createBook(request, coverImage);

        assertThat(created.getCoverImageUrl()).isEqualTo("https://storage.example.com/book-covers/uuid.jpg");
    }

    @Test
    @DisplayName("이미지가 아닌 파일을 표지로 올리면 예외가 발생한다")
    void createBookWithInvalidImageFileThrows() {
        CreateBookRequest request = new CreateBookRequest("제목", "작가", "출판사", 300, "isbn");
        MockMultipartFile invalidFile = new MockMultipartFile("coverImage", "cover.txt", "text/plain", "data".getBytes());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bookService.createBook(request, invalidFile))
                .isInstanceOf(BookException.class);
    }

    @Test
    @DisplayName("내가 최근에 남긴 도서 목록은 최근 활동 순서를 그대로 유지한다")
    void getRecentBooksKeepsActivityOrder() {
        Pageable pageable = PageRequest.of(0, 20);
        Book book1 = book(1L, "책1");
        Book book2 = book(2L, "책2");
        Book book3 = book(3L, "책3");
        given(bookQueryRepository.findRecentlyActiveBookIds(10L, null, pageable))
                .willReturn(new PageImpl<>(List.of(3L, 1L, 2L), pageable, 3));
        given(bookRepository.findAllById(List.of(3L, 1L, 2L)))
                .willReturn(List.of(book1, book2, book3));

        Page<Book> results = bookService.getRecentBooks(10L, null, pageable);

        assertThat(results.getContent()).containsExactly(book3, book1, book2);
        assertThat(results.getTotalElements()).isEqualTo(3);
    }

    @Test
    @DisplayName("내가 최근에 남긴 도서 목록 조회 시 keyword를 QueryRepository로 그대로 전달한다")
    void getRecentBooksForwardsKeyword() {
        Pageable pageable = PageRequest.of(0, 20);
        Book book1 = book(1L, "책1");
        given(bookQueryRepository.findRecentlyActiveBookIds(10L, "책1", pageable))
                .willReturn(new PageImpl<>(List.of(1L), pageable, 1));
        given(bookRepository.findAllById(List.of(1L))).willReturn(List.of(book1));

        Page<Book> results = bookService.getRecentBooks(10L, "책1", pageable);

        assertThat(results.getContent()).containsExactly(book1);
    }

    @Test
    @DisplayName("인기 도서 목록을 조회하면 QueryRepository 결과를 그대로 반환한다")
    void getPopularBooks() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<BookActivityProjection> expected = new PageImpl<>(
                List.of(new BookActivityProjection(1L, "책1", "작가", "출판사", "cover", 5, 10, 5)), pageable, 1);
        given(bookQueryRepository.findPopularBooks(pageable)).willReturn(expected);

        Page<BookActivityProjection> results = bookService.getPopularBooks(pageable);

        assertThat(results).isEqualTo(expected);
    }

    @Test
    @DisplayName("offset을 지정하지 않으면 전체 목록 중 가운데 위치를 offset으로 계산한다")
    void getHomeCarouselBooksResolvesCenterOffsetWhenOffsetIsNull() {
        given(bookQueryRepository.countCarouselBooks()).willReturn(100L);
        given(bookQueryRepository.findCarouselBooks(40L, 20))
                .willReturn(List.of(new BookActivityProjection(1L, "책1", "작가", "출판사", "cover", 5, 10, 5)));

        BookCarouselPage result = bookService.getHomeCarouselBooks(null, 20);

        assertThat(result.offset()).isEqualTo(40L);
        assertThat(result.totalElements()).isEqualTo(100L);
        assertThat(result.books()).hasSize(1);
    }

    @Test
    @DisplayName("offset을 직접 지정하면 그 값을 그대로 사용해 조회한다")
    void getHomeCarouselBooksUsesGivenOffset() {
        given(bookQueryRepository.countCarouselBooks()).willReturn(100L);
        given(bookQueryRepository.findCarouselBooks(60L, 20)).willReturn(List.of());

        BookCarouselPage result = bookService.getHomeCarouselBooks(60L, 20);

        assertThat(result.offset()).isEqualTo(60L);
    }

    @Test
    @DisplayName("전체 개수가 size보다 작으면 가운데 offset은 0이다")
    void getHomeCarouselBooksClampsCenterOffsetToZero() {
        given(bookQueryRepository.countCarouselBooks()).willReturn(5L);
        given(bookQueryRepository.findCarouselBooks(0L, 20)).willReturn(List.of());

        BookCarouselPage result = bookService.getHomeCarouselBooks(null, 20);

        assertThat(result.offset()).isEqualTo(0L);
    }

    @Test
    @DisplayName("내 서재 조회는 표준 page/size 페이지네이션과 opinionCountScope를 그대로 리포지토리에 위임한다")
    void getMyLibraryBooksDelegatesToRepository() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<MyLibraryBookProjection> expected = new PageImpl<>(
                List.of(new MyLibraryBookProjection(1L, "책1", "작가", "출판사", "cover", null, null, 5, 10)), pageable, 1);
        given(bookQueryRepository.findMyLibraryBooks(10L, pageable, OpinionCountScope.ALL)).willReturn(expected);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(10L, pageable, OpinionCountScope.ALL);

        assertThat(results).isEqualTo(expected);
    }

    @Test
    @DisplayName("내 서재 조회는 opinionCountScope가 MINE이어도 그대로 리포지토리에 위임한다")
    void getMyLibraryBooksDelegatesMineScopeToRepository() {
        Pageable pageable = PageRequest.of(1, 20);
        Page<MyLibraryBookProjection> expected = new PageImpl<>(
                List.of(new MyLibraryBookProjection(1L, "책1", "작가", "출판사", "cover", null, null, 5, 0)), pageable, 21);
        given(bookQueryRepository.findMyLibraryBooks(10L, pageable, OpinionCountScope.MINE)).willReturn(expected);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(10L, pageable, OpinionCountScope.MINE);

        assertThat(results).isEqualTo(expected);
    }

    @Test
    @DisplayName("비로그인 사용자가 내 서재를 조회하면 리포지토리 대신 샘플 도서 1건을 실제 샘플 데이터 집계값과 함께 반환한다")
    void getMyLibraryBooksReturnsSampleWhenGuest() {
        Pageable pageable = PageRequest.of(0, 20);
        given(bookRepository.findByIsbn(SampleLibraryBook.ISBN))
                .willReturn(Optional.of(book(18L, "빵충 사육 준수 사항")));
        given(bookQueryRepository.countSamplePassages(18L)).willReturn(2L);
        given(bookQueryRepository.countSampleOpinions(18L)).willReturn(2L);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(null, pageable, OpinionCountScope.ALL);

        assertThat(results.getTotalElements()).isEqualTo(1);
        MyLibraryBookProjection sample = results.getContent().get(0);
        assertThat(sample.bookId()).isEqualTo(18L);
        assertThat(sample.title()).isEqualTo("빵충 사육 준수 사항");
        assertThat(sample.passageCount()).isEqualTo(2L);
        assertThat(sample.opinionCount()).isEqualTo(2L);
        assertThat(sample.groupId()).isNull();
        verifyNoInteractions(userBookStatusRepository);
    }

    @Test
    @DisplayName("비로그인 사용자가 opinionCountScope=MINE으로 조회하면 샘플 도서의 내 흔적 수는 0이다")
    void getMyLibraryBooksReturnsSampleWithZeroOpinionCountForMineScope() {
        Pageable pageable = PageRequest.of(0, 20);
        given(bookRepository.findByIsbn(SampleLibraryBook.ISBN))
                .willReturn(Optional.of(book(18L, "빵충 사육 준수 사항")));
        given(bookQueryRepository.countSamplePassages(18L)).willReturn(2L);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(null, pageable, OpinionCountScope.MINE);

        assertThat(results.getTotalElements()).isEqualTo(1);
        assertThat(results.getContent().get(0).passageCount()).isEqualTo(2L);
        assertThat(results.getContent().get(0).opinionCount()).isZero();
    }

    @Test
    @DisplayName("로그인했지만 서재에 책이 하나도 없는 계정이 조회해도 샘플 도서를 반환하지 않는다")
    void getMyLibraryBooksDoesNotReturnSampleWhenAccountHasNoBooks() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<MyLibraryBookProjection> empty = new PageImpl<>(List.of(), pageable, 0);
        given(bookQueryRepository.findMyLibraryBooks(10L, pageable, OpinionCountScope.ALL)).willReturn(empty);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(10L, pageable, OpinionCountScope.ALL);

        assertThat(results.getContent()).isEmpty();
        assertThat(results.getTotalElements()).isZero();
        verifyNoInteractions(bookRepository);
    }

    @Test
    @DisplayName("비로그인 사용자도 첫 페이지가 아니면 샘플 도서를 반복해서 반환하지 않는다")
    void getMyLibraryBooksDoesNotRepeatSampleOnLaterPagesWhenGuest() {
        Pageable secondPage = PageRequest.of(1, 20);

        Page<MyLibraryBookProjection> results = bookService.getMyLibraryBooks(null, secondPage, OpinionCountScope.ALL);

        assertThat(results.getContent()).isEmpty();
        assertThat(results.getTotalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("로그인한 사용자가 도서 상세를 조회하면 myStatus/myCurrentPage를 함께 반환한다")
    void getBookDetailIncludesMyStatusWhenLoggedIn() {
        BookDetailProjection projection = new BookDetailProjection(1L, "책1", "작가", "출판사", 300, "cover", 5, 10);
        UserBookStatus status = UserBookStatus.builder()
                .user(null).book(book(1L, "책1")).status(ReadingStatus.READING).currentPage(87).build();
        given(bookQueryRepository.findBookDetail(1L)).willReturn(Optional.of(projection));
        given(userBookStatusRepository.findByUserIdAndBookId(10L, 1L)).willReturn(Optional.of(status));

        BookDetail result = bookService.getBookDetail(1L, 10L);

        assertThat(result.book()).isEqualTo(projection);
        assertThat(result.myStatus()).isSameAs(status);
    }

    @Test
    @DisplayName("비로그인 요청은 UserBookStatus를 조회하지 않고 myStatus를 null로 반환한다")
    void getBookDetailSkipsMyStatusWhenNotLoggedIn() {
        BookDetailProjection projection = new BookDetailProjection(1L, "책1", "작가", "출판사", 300, "cover", 5, 10);
        given(bookQueryRepository.findBookDetail(1L)).willReturn(Optional.of(projection));

        BookDetail result = bookService.getBookDetail(1L, null);

        assertThat(result.myStatus()).isNull();
        verifyNoInteractions(userBookStatusRepository);
    }

    @Test
    @DisplayName("존재하지 않는 도서를 조회하면 BOOK_NOT_FOUND 예외가 발생한다")
    void getBookDetailThrowsWhenBookNotFound() {
        given(bookQueryRepository.findBookDetail(1L)).willReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> bookService.getBookDetail(1L, null))
                .isInstanceOf(BookException.class);
    }
}
