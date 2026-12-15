package com.emotioncompanion;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;

final class MemoryScope {
    static final String CATEGORIES = "interest|preference|goal|other";
    static final Settings DEFAULT = new Settings(true, List.of());
    private static final java.util.regex.Pattern PREFIX = java.util.regex.Pattern.compile(
            "^(?:请你?|我希望你)?(?:以后)?(?:不要(?:再)?记住|别(?:再)?记住|忘掉|忘记|删除记忆[：:]?)(.*)$");
    private static final java.util.regex.Pattern REFERENCE = java.util.regex.Pattern.compile(
            "^(这件事|刚才的事|刚才那件事|这条记忆)(?:以后)?(?:不要(?:再)?记住|别(?:再)?记住|忘掉|忘记)$");

    private MemoryScope() {}

    record Settings(@NotNull Boolean enabled, @NotNull @Size(max = 4)
                    List<@NotNull @Pattern(regexp = CATEGORIES) String> pausedCategories) {}

    record StoredSettings(boolean enabled, String paused) {
        Settings view() {
            return new Settings(enabled, Arrays.stream(paused.split(",")).filter(s -> !s.isBlank()).toList());
        }
    }

    record RecentTurn(String id, String userMessageId, String usedMemoryId, boolean memorySourceHidden) {}
    record SuggestionRequest(@jakarta.validation.constraints.NotBlank @Size(max = 36) String sourceMessageId) {}
    record SuggestionInput(String text) {}
    record Suggestion(String text, String category) {}

    // Legacy clients omitted the category. Keep a narrow allow-list, never infer from a topic alone.
    private static final java.util.regex.Pattern LISTENING = java.util.regex.Pattern.compile(
            "我(?:更)?需要(?:你)?(?:先)?(?:被倾听|听我说|听我讲)[。！!]*");

    static String category(String category, String text) {
        if (category != null) return category;
        return LISTENING.matcher(text.strip()).matches() ? "preference" : "other";
    }

    static boolean legacyListening(Domain.MemoryCandidate item) {
        return "other".equals(item.category()) && LISTENING.matcher(item.text().strip()).matches();
    }

    static String forgetTarget(String text) {
        String request = normalize(text);
        if (REFERENCE.matcher(request).matches()) return "";
        var prefix = PREFIX.matcher(request);
        if (!prefix.matches()) return null;
        String target = prefix.group(1).strip();
        return List.of("", "这件事", "刚才的事", "刚才那件事", "这条记忆", "刚才说的事").contains(target) ? "" : target;
    }

    static String normalize(String text) {
        return text.strip().replaceFirst("[。！!？?]+$", "")
                .replace("我一直很喜欢", "我喜欢").replace("我很喜欢", "我喜欢");
    }
}
