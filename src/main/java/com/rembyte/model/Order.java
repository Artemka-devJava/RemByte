package com.rembyte.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@JsonIgnoreProperties(value = {"hibernateLazyInitializer", "handler"}, ignoreUnknown = true)
@Entity
@Table(name = "orders", indexes = {
        @Index(name = "idx_orders_status", columnList = "status"),
        @Index(name = "idx_orders_created_at", columnList = "created_at"),
        @Index(name = "idx_orders_client", columnList = "client_id"),
        @Index(name = "idx_orders_assignee", columnList = "assignee_id"),
        @Index(name = "idx_orders_due_date", columnList = "due_date"),
        @Index(name = "idx_orders_device", columnList = "device_id")
})
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Column(nullable = false)
    private String status = "NEW";

    @Column(columnDefinition = "TEXT")
    private String deviceDescription;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<OrderLine> lines = new ArrayList<>();

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal totalPrice = Money.ZERO;

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal paidAmount = Money.ZERO;

    /** Себестоимость расходных материалов, потраченных на заказ (вычитается из выручки при расчёте прибыли). */
    @Column(name = "material_cost", nullable = false, precision = Money.PRECISION, scale = Money.SCALE,
            columnDefinition = "decimal(12,2) default 0")
    private BigDecimal materialCost = Money.ZERO;

    @Column(columnDefinition = "TEXT")
    private String notes;

    /**
     * Комментарий для клиента: виден на публичной странице «Статус ремонта»
     * (/status) без входа в систему. Внутренние заметки — в {@link #notes}.
     */
    @Column(name = "public_comment", columnDefinition = "TEXT")
    private String publicComment;

    /** Мастер-исполнитель. Наружу — только assigneeId/assigneeName. */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assignee_id")
    private AppUser assignee;

    /** Плановая дата готовности (обещана клиенту). */
    @Column(name = "due_date")
    private LocalDate dueDate;

    /** Устройство из карточки клиента (если выбрано). Наружу — deviceId/deviceLabel. */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "device_id")
    private ClientDevice device;

    /** Гарантия на работы по заказу, дней (отсчёт от даты завершения). */
    @Column(name = "warranty_days")
    private Integer warrantyDays;

    /** Если это гарантийный случай — id исходного заказа. */
    @Column(name = "warranty_parent_id")
    private Long warrantyParentId;

    // Из JSON формы приходят только id; сервис превращает их в связи.
    @Transient @JsonIgnore private Long assigneeIdInput;
    @Transient @JsonIgnore private Long deviceIdInput;

    // Храним в БД как строки с разделителем; наружу отдаем как JSON-массивы.
    @JsonIgnore
    @Column(name = "photo_urls", columnDefinition = "TEXT")
    private String photoUrlsStorage;

    @JsonIgnore
    @Column(name = "video_urls", columnDefinition = "TEXT")
    private String videoUrlsStorage;

    @JsonIgnore
    @Column(name = "file_urls", columnDefinition = "TEXT")
    private String fileUrlsStorage;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime completedAt;
    private LocalDateTime updatedAt = LocalDateTime.now();

    public Order() {}
    public Order(String orderNumber, Client client) {
        this.orderNumber = orderNumber;
        this.client = client;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getOrderNumber() { return orderNumber; }
    public void setOrderNumber(String orderNumber) { this.orderNumber = orderNumber; }

    public Client getClient() { return client; }
    public void setClient(Client client) { this.client = client; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getDeviceDescription() { return deviceDescription; }
    public void setDeviceDescription(String deviceDescription) { this.deviceDescription = deviceDescription; }

    public List<OrderLine> getLines() { return lines; }

    /** Полная замена состава заказа: старые строки удаляются (orphanRemoval), новые привязываются. */
    public void setLines(List<OrderLine> newLines) {
        this.lines.clear();
        if (newLines != null) {
            int i = 0;
            for (OrderLine line : newLines) {
                if (line == null) continue;
                line.setOrder(this);
                if (line.getSortOrder() == null || line.getSortOrder() == 0) {
                    line.setSortOrder(i);
                }
                this.lines.add(line);
                i++;
            }
        }
        recalcTotal();
    }

    public void addLine(OrderLine line) {
        if (line == null) return;
        line.setOrder(this);
        line.setSortOrder(this.lines.size());
        this.lines.add(line);
        recalcTotal();
    }

    public boolean removeLine(Long lineId) {
        boolean removed = this.lines.removeIf(l -> l.getId() != null && l.getId().equals(lineId));
        if (removed) recalcTotal();
        return removed;
    }

    /** Пересчитать {@link #totalPrice} как сумму строк (цена × количество). */
    public void recalcTotal() {
        BigDecimal sum = Money.ZERO;
        for (OrderLine line : this.lines) {
            sum = sum.add(Money.nz(line.getLineTotal()));
        }
        this.totalPrice = sum;
    }

    public BigDecimal getTotalPrice() { return totalPrice; }
    public void setTotalPrice(BigDecimal totalPrice) { this.totalPrice = Money.nz(totalPrice); }

    public BigDecimal getPaidAmount() { return paidAmount; }
    public void setPaidAmount(BigDecimal paidAmount) { this.paidAmount = Money.nz(paidAmount); }

    public BigDecimal getMaterialCost() { return materialCost; }
    public void setMaterialCost(BigDecimal materialCost) { this.materialCost = Money.nonNegative(materialCost); }

    /** Себестоимость деталей со склада, поставленных в этот заказ. */
    public BigDecimal getPartsCost() {
        BigDecimal sum = Money.ZERO;
        for (OrderLine line : this.lines) {
            sum = sum.add(Money.nz(line.getPartCost()));
        }
        return sum;
    }

    /** Прибыль по заказу: сумма заказа минус расходники и детали со склада. */
    public BigDecimal getNetProfit() {
        return Money.nz(totalPrice).subtract(Money.nz(materialCost)).subtract(getPartsCost());
    }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    @JsonProperty("publicComment")
    public String getPublicComment() { return publicComment; }
    @JsonProperty("publicComment")
    public void setPublicComment(String publicComment) { this.publicComment = publicComment; }

    // ── Мастер ──
    public AppUser getAssignee() { return assignee; }
    public void setAssignee(AppUser assignee) { this.assignee = assignee; }

    @JsonProperty("assigneeId")
    public Long getAssigneeId() { return assignee != null ? assignee.getId() : assigneeIdInput; }
    @JsonProperty("assigneeId")
    public void setAssigneeId(Long id) { this.assigneeIdInput = id; }

    @JsonProperty("assigneeName")
    public String getAssigneeName() {
        if (assignee == null) return null;
        String dn = assignee.getDisplayName();
        return dn != null && !dn.isBlank() ? dn : assignee.getUsername();
    }

    // ── Срок ──
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }

    /** Срок прошёл, а заказ ещё в работе. */
    @JsonProperty("overdue")
    public boolean isOverdue() {
        return dueDate != null && dueDate.isBefore(LocalDate.now()) && OrderStatus.isActive(status);
    }

    // ── Устройство ──
    public ClientDevice getDevice() { return device; }
    public void setDevice(ClientDevice device) { this.device = device; }

    @JsonProperty("deviceId")
    public Long getDeviceId() { return device != null ? device.getId() : deviceIdInput; }
    @JsonProperty("deviceId")
    public void setDeviceId(Long id) { this.deviceIdInput = id; }

    @JsonProperty("deviceLabel")
    public String getDeviceLabel() { return device != null ? device.getLabel() : null; }

    // ── Гарантия ──
    public Integer getWarrantyDays() { return warrantyDays; }
    public void setWarrantyDays(Integer warrantyDays) {
        this.warrantyDays = warrantyDays == null || warrantyDays <= 0 ? null : warrantyDays;
    }

    public Long getWarrantyParentId() { return warrantyParentId; }
    public void setWarrantyParentId(Long warrantyParentId) { this.warrantyParentId = warrantyParentId; }

    /** Гарантия действует по эту дату включительно (от даты завершения заказа). */
    @JsonProperty("warrantyUntil")
    public LocalDate getWarrantyUntil() {
        if (warrantyDays == null || completedAt == null) return null;
        return completedAt.toLocalDate().plusDays(warrantyDays);
    }

    @JsonProperty("warrantyActive")
    public boolean isWarrantyActive() {
        LocalDate until = getWarrantyUntil();
        return until != null && !LocalDate.now().isAfter(until);
    }

    @JsonProperty("photoUrls")
    public List<String> getPhotoUrls() { return parseStoredUrls(photoUrlsStorage); }
    @JsonProperty("photoUrls")
    public void setPhotoUrls(List<String> photoUrls) { this.photoUrlsStorage = joinUrls(photoUrls); }

    @JsonProperty("videoUrls")
    public List<String> getVideoUrls() { return parseStoredUrls(videoUrlsStorage); }
    @JsonProperty("videoUrls")
    public void setVideoUrls(List<String> videoUrls) { this.videoUrlsStorage = joinUrls(videoUrls); }

    @JsonProperty("fileUrls")
    public List<String> getFileUrls() { return parseStoredUrls(fileUrlsStorage); }
    @JsonProperty("fileUrls")
    public void setFileUrls(List<String> fileUrls) { this.fileUrlsStorage = joinUrls(fileUrls); }

    public void addPhotoUrls(List<String> newUrls) {
        if (newUrls == null || newUrls.isEmpty()) return;
        List<String> merged = new ArrayList<>(getPhotoUrls());
        merged.addAll(newUrls);
        setPhotoUrls(merged);
    }

    public void addVideoUrls(List<String> newUrls) {
        if (newUrls == null || newUrls.isEmpty()) return;
        List<String> merged = new ArrayList<>(getVideoUrls());
        merged.addAll(newUrls);
        setVideoUrls(merged);
    }

    public void addFileUrls(List<String> newUrls) {
        if (newUrls == null || newUrls.isEmpty()) return;
        List<String> merged = new ArrayList<>(getFileUrls());
        merged.addAll(newUrls);
        setFileUrls(merged);
    }

    public boolean removeAttachmentUrl(String attachmentUrl) {
        if (attachmentUrl == null || attachmentUrl.isBlank()) return false;

        List<String> photos = new ArrayList<>(getPhotoUrls());
        List<String> videos = new ArrayList<>(getVideoUrls());
        List<String> files  = new ArrayList<>(getFileUrls());

        boolean removedPhoto = photos.removeIf(url -> attachmentUrl.equals(url));
        boolean removedVideo = videos.removeIf(url -> attachmentUrl.equals(url));
        boolean removedFile  = files.removeIf(url -> attachmentUrl.equals(url));

        if (removedPhoto) setPhotoUrls(photos);
        if (removedVideo) setVideoUrls(videos);
        if (removedFile)  setFileUrls(files);

        return removedPhoto || removedVideo || removedFile;
    }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public String getPaymentStatus() {
        BigDecimal paid = Money.nz(paidAmount);
        if (paid.signum() <= 0) return "Не оплачено";
        if (paid.compareTo(Money.nz(totalPrice)) < 0) return "Частично оплачено";
        return "Оплачено";
    }

    public BigDecimal getBalance() {
        return Money.nonNegative(Money.nz(totalPrice).subtract(Money.nz(paidAmount)));
    }

    private List<String> parseStoredUrls(String raw) {
        if (raw == null || raw.isBlank()) return new ArrayList<>();
        return Arrays.stream(raw.split("\\n"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    private String joinUrls(List<String> urls) {
        if (urls == null || urls.isEmpty()) return null;
        return urls.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .collect(Collectors.joining("\n"));
    }
}

