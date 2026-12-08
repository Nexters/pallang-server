package com.nexters.palang.domain.book.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

// 직접 등록 폼의 ISBN 칸은 자유 입력이라 책에 적힌 표기가 그대로 들어온다(#235). 예:
//   "978-89-497-0121-9 03840"  (뒤표지 바코드의 부가기호 5자리까지 입력)
//   "ISBN 978-89-497-0121-9"   (판권면 표기)
//   "8949701216 9788949701219" (ISBN10과 ISBN13을 함께 입력)
// 저장 컬럼은 varchar(20)이라 이런 값을 그대로 넣으면 등록 전체가 500으로 실패했다.
// 하이픈·공백·"ISBN" 표기를 걷어내 13자리를 우선, 없으면 10자리를 쓰고, 둘 다 없으면 null을 돌려준다.
// ISBN은 선택 항목이므로 인식하지 못한 값 때문에 등록을 막지 않는다.
// 카카오 검색 결과에는 978/979로 시작하지 않는 13자리 값도 있어(예: 4808949701219) 접두어·체크섬으로는 거르지 않는다.
public final class IsbnNormalizer {

    private static final Pattern HYPHENS = Pattern.compile("[-‐‑‒–—―−]");
    private static final Pattern NON_ISBN_CHARS = Pattern.compile("[^0-9X]+");
    private static final Pattern ISBN13 = Pattern.compile("\\d{13}");
    private static final Pattern ISBN10 = Pattern.compile("\\d{9}[\\dX]");

    private IsbnNormalizer() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String withoutHyphens = HYPHENS.matcher(raw.toUpperCase(Locale.ROOT)).replaceAll("");
        List<String> tokens = Arrays.stream(NON_ISBN_CHARS.split(withoutHyphens))
                .filter(token -> !token.isEmpty())
                .toList();
        return findFirst(tokens, ISBN13)
                .or(() -> findFirst(tokens, ISBN10))
                // "978 89 497 0121 9"처럼 숫자 묶음 사이를 공백으로 띄운 경우
                .or(() -> matchWhole(String.join("", tokens)))
                .orElse(null);
    }

    private static Optional<String> findFirst(List<String> tokens, Pattern pattern) {
        return tokens.stream().filter(token -> pattern.matcher(token).matches()).findFirst();
    }

    private static Optional<String> matchWhole(String joined) {
        if (ISBN13.matcher(joined).matches() || ISBN10.matcher(joined).matches()) {
            return Optional.of(joined);
        }
        return Optional.empty();
    }
}
