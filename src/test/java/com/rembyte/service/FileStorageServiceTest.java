package com.rembyte.service;

import com.rembyte.model.Client;
import com.rembyte.model.Order;
import com.rembyte.model.OrderAttachment;
import com.rembyte.repository.OrderAttachmentRepository;
import com.rembyte.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileStorageServiceTest {

    @Mock OrderRepository orderRepository;
    @Mock OrderAttachmentRepository orderAttachmentRepository;
    FileStorageService service;

    @BeforeEach
    void setUp() {
        service = new FileStorageService(orderRepository, orderAttachmentRepository);
        ReflectionTestUtils.setField(service, "uploadDir", "uploads");
        ReflectionTestUtils.setField(service, "maxFilesPerRequest", 10);
        ReflectionTestUtils.setField(service, "allowedImageExtensionsRaw", ".jpg,.jpeg,.png,.webp,.gif");
        ReflectionTestUtils.setField(service, "allowedVideoExtensionsRaw", ".mp4,.webm,.mov,.m4v");
        ReflectionTestUtils.setField(service, "allowedFileExtensionsRaw", ".txt,.pdf,.doc,.docx,.xls,.xlsx,.csv,.rtf");
        ReflectionTestUtils.setField(service, "maxImageSize", DataSize.ofMegabytes(15));
        ReflectionTestUtils.setField(service, "maxVideoSize", DataSize.ofMegabytes(120));
        ReflectionTestUtils.setField(service, "maxFileSize", DataSize.ofMegabytes(20));
        service.init();

        Client client = new Client("Иван", "+79990000001");
        Order order = new Order("ФБ-1", client);
        order.setId(1L);
        lenient().when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        lenient().when(orderAttachmentRepository.save(any(OrderAttachment.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void saveOrderAttachments_noFilesThrows() {
        assertThatThrownBy(() -> service.saveOrderAttachments(1L, new MultipartFile[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.saveOrderAttachments(1L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void saveOrderAttachments_tooManyFilesThrows() {
        ReflectionTestUtils.setField(service, "maxFilesPerRequest", 1);
        MultipartFile[] files = {
                new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1}),
                new MockMultipartFile("files", "b.jpg", "image/jpeg", new byte[]{1})
        };

        assertThatThrownBy(() -> service.saveOrderAttachments(1L, files))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void saveOrderAttachments_missingOrderThrows() {
        when(orderRepository.findById(99L)).thenReturn(Optional.empty());
        MultipartFile[] files = {new MockMultipartFile("files", "a.jpg", "image/jpeg", new byte[]{1})};

        assertThatThrownBy(() -> service.saveOrderAttachments(99L, files))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void saveOrderAttachments_disallowedExtensionRejected() {
        MultipartFile[] files = {
                new MockMultipartFile("files", "virus.exe", "application/octet-stream", new byte[]{1, 2, 3})
        };

        assertThatThrownBy(() -> service.saveOrderAttachments(1L, files))
                .isInstanceOf(IllegalArgumentException.class);
        verify(orderAttachmentRepository, never()).save(any());
    }

    @Test
    void saveOrderAttachments_oversizedImageRejected() {
        ReflectionTestUtils.setField(service, "maxImageSize", DataSize.ofBytes(10));
        MultipartFile[] files = {
                new MockMultipartFile("files", "photo.jpg", "image/jpeg", new byte[20])
        };

        assertThatThrownBy(() -> service.saveOrderAttachments(1L, files))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("фото");
    }

    @Test
    void saveOrderAttachments_validImageIsSavedAsPhotoAndSkipsEmptyFiles() {
        MultipartFile[] files = {
                new MockMultipartFile("files", "photo.jpg", "image/jpeg", new byte[]{1, 2, 3}),
                new MockMultipartFile("files", "", "image/jpeg", new byte[0])
        };

        FileStorageService.UploadResult result = service.saveOrderAttachments(1L, files);

        assertThat(result.photoUrls()).hasSize(1);
        assertThat(result.photoUrls().get(0)).startsWith("/uploads/orders/1/").endsWith(".jpg");
        assertThat(result.videoUrls()).isEmpty();
        assertThat(result.fileUrls()).isEmpty();

        ArgumentCaptor<OrderAttachment> captor = ArgumentCaptor.forClass(OrderAttachment.class);
        verify(orderAttachmentRepository).save(captor.capture());
        assertThat(captor.getValue().getAttachmentType()).isEqualTo(OrderAttachment.AttachmentType.PHOTO);
    }

    @Test
    void saveOrderAttachments_allowedDocumentIsSavedAsFile() {
        MultipartFile[] files = {
                new MockMultipartFile("files", "report.pdf", "application/pdf", new byte[]{1, 2, 3})
        };

        FileStorageService.UploadResult result = service.saveOrderAttachments(1L, files);

        assertThat(result.fileUrls()).hasSize(1);
        assertThat(result.fileUrls().get(0)).endsWith(".pdf");
    }

    @Test
    void deleteOrderAttachment_rejectsPathTraversalAttempts() {
        assertThatThrownBy(() -> service.deleteOrderAttachment(1L, "/uploads/orders/1/../../etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deleteOrderAttachment(1L, "/uploads/orders/1/sub/dir.jpg"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deleteOrderAttachment(1L, "/uploads/orders/2/other-order.jpg"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deleteOrderAttachment(1L, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteOrderAttachment_removesMatchingDbRow() {
        when(orderAttachmentRepository.deleteByOrderIdAndStoredName(1L, "abc.jpg")).thenReturn(1L);

        service.deleteOrderAttachment(1L, "/uploads/orders/1/abc.jpg");

        verify(orderAttachmentRepository).deleteByOrderIdAndStoredName(1L, "abc.jpg");
    }
}
