package com.emotioncompanion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

final class StyleProfile {
    private StyleProfile() {}

    enum Source { description, excerpt, txt }
    enum Permission { own, authorized }
    enum Length { shortReply, balanced, detailed }
    enum Tone { soft, lively, calm }
    enum Humor { none, light, playful }
    enum Emotion { understated, reflective, expressive }
    enum Comfort { listen, validate, ground, giveSpace }
    enum Advice { onlyAsked, options, smallStep }
    enum Questions { rare, occasional, frequent }
    enum Cadence { even, brisk, spacious }
    enum Warmth { reserved, balanced, warm }
    enum Happy { acknowledge, celebrate, explore }
    enum Sad { soften, listen, giveSpace }
    enum Expression { acknowledge, mirror, invite, summarize }

    record Features(@NotNull Length length, @Min(1) @Max(12_000) Integer averageSentenceChars, @NotNull Tone tone,
                    @NotNull Humor humor, @NotNull Emotion emotion, @NotNull Comfort comfort, @NotNull Advice advice,
                    @NotNull Questions questions, @NotNull Cadence cadence, @NotNull Warmth warmth, @NotNull Happy happy,
                    @NotNull Sad sad, @NotNull @Size(max = 4) List<@NotNull Expression> expressions) {}

    record Save(@NotBlank @Size(max = 32) String name, @NotNull @Size(max = 240) String description,
                @NotNull @Valid Features features, @NotNull Source source, boolean confirmed) {}
    record Card(String id, String name, String description, Features features, Source source,
                boolean confirmed, Instant createdAt, Instant updatedAt) {}
    record Selection(@Size(max = 36) String styleId, boolean paused) {}
    record Library(List<Card> cards, Selection selection) {}
    record ImportRequest(@NotNull Source source, @NotBlank @Size(max = 12_000) String text) {}
    record AnalysisInput(Source source, String text) {}
    record ImportPreview(String id, Source source, String text) {}
    record Consent(@NotNull Permission permission, boolean confirmed) {}
    record PreviewRequest(@NotBlank @Size(max = 1000) String text, @NotNull @Valid Features features, boolean confirmed) {}
    record PreviewInput(String text, Features features, Domain.CompanionProfile companion) {}
    record Variant(String variant, Domain.AgentReply reply) {}
    record Comparison(List<Variant> variants) {}
}
