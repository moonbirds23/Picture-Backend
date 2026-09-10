package com.moonbird.picturebackend.controller;

import com.moonbird.picturebackend.exception.BusinessException;
import com.moonbird.picturebackend.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fast SQL-shape contract for the G3.1 recall scopes (launch-plan §5.2). The endpoint-level
 * positive/negative cases live in {@code PostgresCoreIntegrationTest}; this test keeps the scope
 * fragments from silently regressing back into a mixed personal/space/public recall.
 */
class GalleryScopeContractTest {

    @Test
    void personalListScopeIsOwnedNonSpaceAndUndeleted() {
        var scope = PictureResourceController.galleryScope(false, 7L);

        assertThat(scope.where())
                .contains("p.deleted_at IS NULL", "p.space_id IS NULL", "p.owner_user_id=?")
                .doesNotContain("core.space", "core.space_user", "visibility='PUBLIC'", "user_picture_favorite");
        // Only the acting user's id is bound: no cross-user enumeration, no space parameter.
        assertThat(scope.args()).containsExactly(7L);
    }

    @Test
    void favoritesViewIsFavoriteRowsOverOwnPersonalOrPublicApproved() {
        var scope = PictureResourceController.galleryScope(true, 7L);

        assertThat(scope.where())
                .contains("core.user_picture_favorite", "p.owner_user_id=?", "p.visibility='PUBLIC'",
                        "p.review_status='APPROVED'", "p.moderation_state='PASS'",
                        "p.moderated_resource_version=p.resource_version")
                .doesNotContain("core.space");
        // favorite owner + personal owner are both the acting user.
        assertThat(scope.args()).containsExactly(7L, 7L);
    }

    @Test
    void catalogPersonalOwnedScopeHasNoPublicOrSpaceRecall() {
        String where = InternalGalleryController.scopeWhere(InternalGalleryController.CatalogScope.PERSONAL_OWNED, 0);

        assertThat(where)
                .contains("p.space_id IS NULL", "p.owner_user_id=?", "p.moderation_state='PASS'",
                        "p.moderated_resource_version=p.resource_version", "p.moderation_policy_version=?")
                .doesNotContain("core.space", "visibility='PUBLIC'", "user_picture_favorite");
    }

    @Test
    void catalogFavoritesScopeIsFavoriteRowsOverPersonalOrPublicApproved() {
        String where = InternalGalleryController.scopeWhere(InternalGalleryController.CatalogScope.PERSONAL_FAVORITES, 0);

        assertThat(where)
                .contains("core.user_picture_favorite", "p.owner_user_id=?", "visibility='PUBLIC'",
                        "review_status='APPROVED'")
                .doesNotContain("core.space");
    }

    @Test
    void catalogExplicitIdsScopeBindsEveryRequestedId() {
        String where = InternalGalleryController.scopeWhere(InternalGalleryController.CatalogScope.EXPLICIT_IDS, 3);

        assertThat(where)
                .contains("p.id IN (?,?,?)", "moderation_state='PASS'")
                .doesNotContain("core.space", "visibility='PUBLIC'", "p.owner_user_id=?");
    }

    @Test
    void explicitIdsAreBoundedValidatedAndDeduplicated() {
        assertThat(InternalGalleryController.explicitIds(List.of(5L, 5L, 7L))).containsExactly(5L, 7L);
        assertThat(InternalGalleryController.explicitIds(LongStream.rangeClosed(1, 100).boxed().toList())).hasSize(100);

        assertThatThrownBy(() -> InternalGalleryController.explicitIds(null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
        assertThatThrownBy(() -> InternalGalleryController.explicitIds(List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
        assertThatThrownBy(() -> InternalGalleryController.explicitIds(List.of(0L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
        assertThatThrownBy(() -> InternalGalleryController.explicitIds(java.util.Arrays.asList(1L, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
        assertThatThrownBy(() -> InternalGalleryController.explicitIds(LongStream.rangeClosed(1, 101).boxed().toList()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
    }

    @Test
    void scopeResolutionDefaultsToPersonalAndRejectsUnknownValues() {
        assertThat(InternalGalleryController.resolveScope(catalog(null, null)))
                .isEqualTo(InternalGalleryController.CatalogScope.PERSONAL_OWNED);
        assertThat(InternalGalleryController.resolveScope(catalog(null, Boolean.TRUE)))
                .isEqualTo(InternalGalleryController.CatalogScope.PERSONAL_FAVORITES);
        assertThat(InternalGalleryController.resolveScope(catalog(" explicit_ids ", Boolean.TRUE)))
                .isEqualTo(InternalGalleryController.CatalogScope.EXPLICIT_IDS);
        // An explicit scope always wins over the legacy favoritedOnly flag.
        assertThat(InternalGalleryController.resolveScope(catalog("PERSONAL_OWNED", Boolean.TRUE)))
                .isEqualTo(InternalGalleryController.CatalogScope.PERSONAL_OWNED);

        assertThatThrownBy(() -> InternalGalleryController.resolveScope(catalog("PUBLIC_MIX", null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PARAMS_ERROR.getCode()));
    }

    private static InternalGalleryController.Catalog catalog(String scope, Boolean favoritedOnly) {
        return new InternalGalleryController.Catalog(0, 20, null, null, List.of(), favoritedOnly, null, scope, null);
    }
}
