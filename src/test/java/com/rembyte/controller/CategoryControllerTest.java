package com.rembyte.controller;

import com.rembyte.model.ServiceCategory;
import com.rembyte.repository.CategoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CategoryControllerTest {

    @Mock CategoryRepository repository;
    CategoryController controller;

    @BeforeEach
    void setUp() {
        controller = new CategoryController(repository);
    }

    @Test
    void create_rejectsDuplicateNameWithoutSaving() {
        ServiceCategory category = new ServiceCategory("Ремонт ноутбуков", "💻");
        when(repository.existsByName("Ремонт ноутбуков")).thenReturn(true);

        ResponseEntity<?> response = controller.create(category);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(Map.of("error", "Категория уже существует"));
        verify(repository, never()).save(any());
    }

    @Test
    void create_savesNewCategoryAndReturns201() {
        ServiceCategory category = new ServiceCategory("Чистка", "🧹");
        when(repository.existsByName("Чистка")).thenReturn(false);
        when(repository.save(category)).thenReturn(category);

        ResponseEntity<?> response = controller.create(category);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(category);
    }

    @Test
    void update_missingCategoryReturns404() {
        when(repository.findById(42L)).thenReturn(Optional.empty());

        ResponseEntity<?> response = controller.update(42L, new ServiceCategory("X", "🔧"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void update_blankIconFallsBackToDefault() {
        ServiceCategory existing = new ServiceCategory("Старое имя", "🧹");
        existing.setId(1L);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));
        when(repository.save(any(ServiceCategory.class))).thenAnswer(i -> i.getArgument(0));

        ServiceCategory data = new ServiceCategory("Новое имя", null);
        ResponseEntity<?> response = controller.update(1L, data);

        ServiceCategory saved = (ServiceCategory) response.getBody();
        assertThat(saved.getName()).isEqualTo("Новое имя");
        assertThat(saved.getIcon()).isEqualTo("🔧");
    }

    @Test
    void getAll_returnsRepositoryContents() {
        when(repository.findAll()).thenReturn(java.util.List.of(new ServiceCategory("A", "a")));

        ResponseEntity<?> response = controller.getAll();

        assertThat(response.getBody()).asList().hasSize(1);
        verify(repository).findAll();
    }

    @Test
    void delete_existingCategoryDelegatesToRepositoryById() {
        when(repository.existsById(5L)).thenReturn(true);

        ResponseEntity<Void> response = controller.delete(5L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(repository).deleteById(5L);
    }

    @Test
    void delete_missingCategoryReturns404WithoutCallingDeleteById() {
        when(repository.existsById(99L)).thenReturn(false);

        ResponseEntity<Void> response = controller.delete(99L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(repository, never()).deleteById(any());
    }
}
