package com.moonbird.picturebackend.moderation;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/** Scripted test double for lifecycle tests; never registered as a production bean. */
public final class StubModerationProvider implements ModerationProvider {

    private final Deque<ModerationResult> results;

    public StubModerationProvider(ModerationResult... results) {
        this.results = new ArrayDeque<>(Arrays.asList(results));
    }

    @Override
    public boolean supports(ModerationScene.ContentKind contentKind) {
        return true;
    }

    @Override
    public ModerationResult moderate(ModerationRequest request) {
        if (results.isEmpty()) {
            throw new IllegalStateException("No scripted moderation result remains");
        }
        return results.removeFirst();
    }

    @Override
    public String providerName() {
        return "STUB";
    }
}
