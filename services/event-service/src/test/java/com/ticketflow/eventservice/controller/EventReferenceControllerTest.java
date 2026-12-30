package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CreateCategoryRequest;
import com.ticketflow.eventservice.persistence.Category;
import com.ticketflow.eventservice.persistence.CategoryRepository;
import com.ticketflow.eventservice.persistence.VenueRepository;
import com.ticketflow.eventservice.service.EventAudit;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EventReferenceControllerTest {
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final EventAudit audit = mock(EventAudit.class);
    private final EventReferenceController controller = new EventReferenceController(
            mock(EntityManager.class), categories, mock(VenueRepository.class), audit
    );

    @Test
    void mapsCategoryNameConstraintViolationToConflictOnPostAndPut() {
        var databaseError = categoryNameViolation();
        when(categories.existsByName("taken")).thenReturn(false);
        when(categories.saveAndFlush(any(Category.class))).thenThrow(databaseError);
        var request = adminRequest();

        assertConflict(() -> controller.createCategory(
                new CreateCategoryRequest("taken", "description"), request
        ));

        when(categories.findById(42L)).thenReturn(Optional.of(new Category("old", "before")));
        when(categories.existsByNameAndIdNot("taken", 42L)).thenReturn(false);
        when(categories.updateById(42L, "taken", "after")).thenThrow(databaseError);

        assertConflict(() -> controller.updateCategory(
                42L, new CreateCategoryRequest("taken", "after"), request
        ));

        verifyNoInteractions(audit);
    }

    @Test
    void propagatesOtherCategoryIntegrityViolations() {
        var databaseError = new DataIntegrityViolationException(
                "duplicate primary key", constraintViolation("category_pkey")
        );
        when(categories.existsByName("new-name")).thenReturn(false);
        when(categories.saveAndFlush(any(Category.class))).thenThrow(databaseError);

        assertThatThrownBy(() -> controller.createCategory(
                new CreateCategoryRequest("new-name", "description"), adminRequest()
        )).isSameAs(databaseError);
        verifyNoInteractions(audit);
    }

    private static void assertConflict(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable action
    ) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                        assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.CONFLICT.value()));
    }

    private static DataIntegrityViolationException categoryNameViolation() {
        return new DataIntegrityViolationException(
                "duplicate category name", constraintViolation("category_name_key")
        );
    }

    private static ConstraintViolationException constraintViolation(String name) {
        var violation = mock(ConstraintViolationException.class);
        when(violation.getConstraintName()).thenReturn(name);
        return violation;
    }

    private static MockHttpServletRequest adminRequest() {
        var request = new MockHttpServletRequest();
        request.setUserPrincipal(() -> "admin-sub");
        return request;
    }
}
