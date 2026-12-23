package com.rembyte.service;

import com.rembyte.model.Money;
import com.rembyte.model.PartItem;
import com.rembyte.model.PartItemPhoto;
import com.rembyte.model.PartLot;
import com.rembyte.model.PartsBudget;
import com.rembyte.repository.PartItemPhotoRepository;
import com.rembyte.repository.PartItemRepository;
import com.rembyte.repository.PartLotRepository;
import com.rembyte.repository.PartsBudgetRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Учёт закупки/перепродажи комплектующих: отдельные детали и сборные лоты.
 * <p>
 * Деталь можно поставить в ремонт по заказу клиента ({@link #useInOrder}): она
 * уходит со склада по себестоимости (бюджет склада получает закупочную цену
 * назад), а прибыль считается уже в заказе — так выручка не задваивается
 * между модулями «Комплектующие» и «Заказы».
 */
@Service
@Transactional
public class PartsService {

    private static final long MAX_PHOTO_BYTES = 15L * 1024 * 1024;
    public static final String STATUS_IN_STOCK = "IN_STOCK";
    public static final String STATUS_SOLD = "SOLD";
    public static final String STATUS_USED = "USED";

    private final PartItemRepository itemRepository;
    private final PartLotRepository lotRepository;
    private final PartItemPhotoRepository photoRepository;
    private final PartsBudgetRepository budgetRepository;

    public PartsService(PartItemRepository itemRepository,
                        PartLotRepository lotRepository,
                        PartItemPhotoRepository photoRepository,
                        PartsBudgetRepository budgetRepository) {
        this.itemRepository = itemRepository;
        this.lotRepository = lotRepository;
        this.photoRepository = photoRepository;
        this.budgetRepository = budgetRepository;
    }

    // ── Детали ─────────────────────────────────────────────────

    public PartItem createItem(PartItem data) {
        PartItem item = new PartItem();
        applyItemFields(item, data);
        item.setStatus(STATUS_IN_STOCK);
        return itemRepository.save(item);
    }

    public List<PartItem> getAllItems(String status) {
        List<PartItem> items = (status == null || status.isBlank())
                ? itemRepository.findAllByOrderByCreatedAtDesc()
                : itemRepository.findByStatusOrderByCreatedAtDesc(status.toUpperCase());
        attachPreviews(items);
        return items;
    }

    /**
     * Постраничный список по статусу. «Продано» включает и детали, поставленные
     * в заказы (USED) — они тоже ушли со склада.
     */
    public Page<PartItem> getItemsPage(String status, Pageable pageable) {
        String normalized = (status == null || status.isBlank()) ? STATUS_SOLD : status.toUpperCase();
        Page<PartItem> page;
        if (STATUS_SOLD.equals(normalized)) {
            page = itemRepository.findByStatusIn(List.of(STATUS_SOLD, STATUS_USED), pageable);
        } else {
            page = itemRepository.findByStatus(normalized, pageable);
        }
        attachPreviews(page.getContent());
        return page;
    }

    public Optional<PartItem> getItemById(Long id) {
        return itemRepository.findById(id).map(item -> {
            attachPreviews(List.of(item));
            return item;
        });
    }

    public PartItem updateItem(Long id, PartItem data) {
        PartItem item = requireItem(id);
        applyItemFields(item, data);
        return itemRepository.save(item);
    }

    private void applyItemFields(PartItem item, PartItem data) {
        item.setTitle(data.getTitle());
        item.setCategory(data.getCategory());
        item.setSource(data.getSource());
        item.setPurchasePrice(data.getPurchasePrice());
        if (data.getPurchaseDate() != null) item.setPurchaseDate(data.getPurchaseDate());
        item.setNotes(data.getNotes());
    }

    public void deleteItem(Long id) {
        PartItem item = requireItem(id);
        if (STATUS_USED.equals(item.getStatus())) {
            throw new IllegalArgumentException("Деталь стоит в заказе — сначала уберите её из заказа");
        }
        photoRepository.deleteByItem_Id(id);
        itemRepository.delete(item);
    }

    public PartItem sellItem(Long id, BigDecimal salePrice, LocalDateTime saleDate) {
        PartItem item = requireItem(id);
        if (item.getLot() != null) {
            throw new IllegalArgumentException(
                    "Деталь в составе лота «" + item.getLot().getTitle() + "» — продайте лот целиком");
        }
        if (STATUS_USED.equals(item.getStatus())) {
            throw new IllegalArgumentException("Деталь уже поставлена в заказ");
        }
        if (salePrice == null) throw new IllegalArgumentException("Не указана цена продажи");
        if (Money.isNegative(salePrice)) throw new IllegalArgumentException("Цена продажи не может быть отрицательной");
        item.setSalePrice(salePrice);
        item.setSaleDate(saleDate != null ? saleDate : LocalDateTime.now());
        item.setStatus(STATUS_SOLD);
        return itemRepository.save(item);
    }

    // ── Детали в заказах ───────────────────────────────────────

    /**
     * Поставить деталь в ремонт по заказу: со склада она уходит по себестоимости.
     * @throws IllegalArgumentException если деталь не на складе или входит в лот
     */
    public PartItem useInOrder(Long itemId, Long orderId) {
        PartItem item = requireItem(itemId);
        if (STATUS_USED.equals(item.getStatus()) && orderId.equals(item.getUsedOrderId())) {
            return item; // уже в этом заказе — идемпотентно
        }
        if (!STATUS_IN_STOCK.equals(item.getStatus())) {
            throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» уже не на складе");
        }
        if (item.getLot() != null) {
            throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» входит в лот «"
                    + item.getLot().getTitle() + "» — сначала разберите лот");
        }
        item.setStatus(STATUS_USED);
        item.setUsedOrderId(orderId);
        item.setSaleDate(LocalDateTime.now());
        item.setSalePrice(item.getPurchasePrice()); // передача по себестоимости
        return itemRepository.save(item);
    }

    /** Вернуть деталь из заказа на склад (строку убрали или заказ удалили). */
    public void releaseFromOrder(Long itemId) {
        itemRepository.findById(itemId).ifPresent(item -> {
            if (!STATUS_USED.equals(item.getStatus())) return;
            item.setStatus(STATUS_IN_STOCK);
            item.setUsedOrderId(null);
            item.setSaleDate(null);
            item.setSalePrice(null);
            itemRepository.save(item);
        });
    }

    public PartItem requireItemForOrder(Long itemId) {
        return requireItem(itemId);
    }

    // ── Фото деталей ───────────────────────────────────────────

    public List<PartItemPhoto> listPhotos(Long itemId) {
        return photoRepository.findByItem_IdOrderByCreatedAtDesc(itemId);
    }

    /**
     * Подставляет каждой детали URL её первого (самого свежего) фото — для превью
     * в карточках списка. Один запрос на весь список, без N+1.
     */
    private void attachPreviews(List<PartItem> items) {
        if (items == null || items.isEmpty()) return;
        List<Long> ids = items.stream()
                .map(PartItem::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return;
        Map<Long, String> previews = photoRepository
                .findByItem_IdInOrderByCreatedAtDescIdDesc(ids)
                .stream()
                .collect(Collectors.toMap(
                        p -> p.getItem().getId(),
                        PartItemPhoto::getUrl,
                        (first, second) -> first));
        for (PartItem item : items) {
            item.setPreviewUrl(previews.get(item.getId()));
        }
    }

    public List<PartItemPhoto> addPhotos(Long itemId, MultipartFile[] files) {
        PartItem item = requireItem(itemId);
        if (files == null || files.length == 0) throw new IllegalArgumentException("Файлы не переданы");

        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            String ct = file.getContentType() == null ? "" : file.getContentType();
            if (!ct.startsWith("image/")) {
                throw new IllegalArgumentException("Только изображения: " + file.getOriginalFilename());
            }
            if (file.getSize() > MAX_PHOTO_BYTES) {
                throw new IllegalArgumentException("Файл больше 15 МБ: " + file.getOriginalFilename());
            }
            PartItemPhoto photo = new PartItemPhoto();
            photo.setItem(item);
            photo.setOriginalName(safeName(file.getOriginalFilename()));
            try {
                ImageDownscaler.Downscaled d = ImageDownscaler.downscaleIfImage(file.getBytes(), ct);
                photo.setContentType(d.contentType());
                photo.setContent(d.content());
            } catch (Exception e) {
                throw new IllegalArgumentException("Не удалось прочитать файл: " + file.getOriginalFilename());
            }
            photoRepository.save(photo);
        }
        return listPhotos(itemId);
    }

    public Optional<PartItemPhoto> getPhoto(Long itemId, Long photoId) {
        return photoRepository.findById(photoId).filter(p -> p.getItem().getId().equals(itemId));
    }

    /** Байты фото вместе с типом — читаются внутри транзакции (LOB — LAZY). */
    public Optional<PhotoData> getPhotoData(Long itemId, Long photoId) {
        return getPhoto(itemId, photoId)
                .map(p -> new PhotoData(p.getContent(), p.getContentType(), p.getOriginalName()));
    }

    public void deletePhoto(Long itemId, Long photoId) {
        getPhoto(itemId, photoId).ifPresent(photoRepository::delete);
    }

    public record PhotoData(byte[] content, String contentType, String name) {}

    // ── Лоты ───────────────────────────────────────────────────

    public List<PartLot> getAllLots() {
        List<PartLot> lots = lotRepository.findAllByOrderByCreatedAtDesc();
        attachPreviews(lots.stream().flatMap(lot -> lot.getItems().stream()).toList());
        return lots;
    }

    public Optional<PartLot> getLotById(Long id) {
        return lotRepository.findById(id).map(lot -> {
            attachPreviews(lot.getItems());
            return lot;
        });
    }

    public PartLot createLot(String title, List<Long> itemIds) {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Укажите название лота");
        if (itemIds == null || itemIds.size() < 2) {
            throw new IllegalArgumentException("В лот нужно выбрать минимум 2 детали");
        }
        PartLot lot = lotRepository.save(new PartLot(title.trim()));
        assignItemsToLot(lot, itemIds);
        attachPreviews(lot.getItems());
        return lot;
    }

    public PartLot updateLotItems(Long lotId, String title, List<Long> itemIds) {
        PartLot lot = requireLot(lotId);
        if (STATUS_SOLD.equals(lot.getStatus())) throw new IllegalArgumentException("Лот уже продан");
        if (title != null && !title.isBlank()) lot.setTitle(title.trim());

        List<PartItem> current = itemRepository.findByLot_Id(lotId);
        for (PartItem item : current) {
            if (itemIds == null || !itemIds.contains(item.getId())) {
                item.setLot(null);
                itemRepository.save(item);
            }
        }
        assignItemsToLot(lot, itemIds);
        PartLot saved = lotRepository.save(lot);
        attachPreviews(saved.getItems());
        return saved;
    }

    private void assignItemsToLot(PartLot lot, List<Long> itemIds) {
        if (itemIds == null) return;
        for (Long itemId : itemIds) {
            PartItem item = requireItem(itemId);
            if (item.getLot() != null && !item.getLot().getId().equals(lot.getId())) {
                throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» уже в другом лоте");
            }
            if (STATUS_USED.equals(item.getStatus())) {
                throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» стоит в заказе");
            }
            if (STATUS_SOLD.equals(item.getStatus()) && (item.getLot() == null || !item.getLot().getId().equals(lot.getId()))) {
                throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» уже продана");
            }
            item.setLot(lot);
            itemRepository.save(item);
            // Держим коллекцию lot.items в актуальном состоянии в памяти: без этого только что
            // созданный/изменённый лот сериализуется с пустым items/costTotal=0 до перезагрузки из БД.
            if (lot.getItems().stream().noneMatch(existing -> existing.getId() != null && existing.getId().equals(item.getId()))) {
                lot.getItems().add(item);
            }
        }
    }

    public PartLot sellLot(Long lotId, BigDecimal salePrice, LocalDateTime saleDate) {
        PartLot lot = requireLot(lotId);
        if (salePrice == null) throw new IllegalArgumentException("Не указана цена продажи");
        if (Money.isNegative(salePrice)) throw new IllegalArgumentException("Цена продажи не может быть отрицательной");
        List<PartItem> items = itemRepository.findByLot_Id(lotId);
        if (items.isEmpty()) throw new IllegalArgumentException("В лоте нет деталей");

        LocalDateTime when = saleDate != null ? saleDate : LocalDateTime.now();
        lot.setSalePrice(salePrice);
        lot.setSaleDate(when);
        lot.setStatus(STATUS_SOLD);
        lotRepository.save(lot);

        for (PartItem item : items) {
            item.setStatus(STATUS_SOLD);
            item.setSaleDate(when);
            itemRepository.save(item);
        }
        return lot;
    }

    /** Разобрать лот: детали возвращаются в самостоятельную продажу, лот удаляется. */
    public void disbandLot(Long lotId) {
        PartLot lot = requireLot(lotId);
        if (STATUS_SOLD.equals(lot.getStatus())) {
            throw new IllegalArgumentException("Лот уже продан — разобрать нельзя");
        }
        List<PartItem> items = itemRepository.findByLot_Id(lotId);
        for (PartItem item : items) {
            item.setLot(null);
            itemRepository.save(item);
        }
        lotRepository.delete(lot);
    }

    // ── Бюджет ─────────────────────────────────────────────────

    public PartsBudget getBudget() {
        return budgetRepository.findById(1L).orElseGet(() -> budgetRepository.save(new PartsBudget()));
    }

    public PartsBudget setStartingAmount(BigDecimal amount) {
        PartsBudget budget = getBudget();
        budget.setStartingAmount(amount);
        budget.setUpdatedAt(LocalDateTime.now());
        return budgetRepository.save(budget);
    }

    // ── Статистика ─────────────────────────────────────────────

    /**
     * Статистика за период [from, to]; null-границы = без ограничения с этой стороны.
     * Все суммы считает БД агрегатными запросами — таблицы в память не грузятся.
     */
    @Transactional(readOnly = true)
    public PartsStatistics getStatistics(LocalDateTime from, LocalDateTime to) {
        PartsStatistics stats = new PartsStatistics();

        // Баланс и стоимость склада — всегда за всё время, независимо от периода.
        // Деталь, ушедшая в заказ, «продана» складом по себестоимости.
        BigDecimal balance = Money.nz(getBudget().getStartingAmount())
                .subtract(Money.nz(itemRepository.sumPurchaseAll()))
                .add(Money.nz(itemRepository.sumStandaloneSalesAll()))
                .add(Money.nz(lotRepository.sumLotSalesAll()))
                .add(Money.nz(itemRepository.sumPurchaseByStatus(STATUS_USED)));
        stats.setCurrentBalance(balance);
        stats.setInventoryValue(itemRepository.sumPurchaseByStatus(STATUS_IN_STOCK));

        LocalDateTime periodFrom = from != null ? from : LocalDateTime.of(2000, 1, 1, 0, 0);
        LocalDateTime periodTo = to != null ? to : LocalDateTime.now();

        Object[] purchased = Agg.row(itemRepository.purchasedBetween(periodFrom, periodTo), 2);
        stats.setPurchasedCount(Agg.count(purchased[0]));
        stats.setPurchasedSum(Agg.money(purchased[1]));

        Object[] standalone = Agg.row(itemRepository.standaloneSoldBetween(periodFrom, periodTo), 3);
        Object[] lots = Agg.row(lotRepository.lotsSoldBetween(periodFrom, periodTo), 2);
        BigDecimal lotRevenue = Agg.money(lots[1]);
        BigDecimal lotCost = Money.nz(itemRepository.lotCostSoldBetween(periodFrom, periodTo));

        stats.setSoldCount(Agg.count(standalone[0]) + Agg.count(lots[0]));
        stats.setRevenueSum(Agg.money(standalone[1]).add(lotRevenue));
        stats.setProfitSum(Agg.money(standalone[2]).add(lotRevenue.subtract(lotCost)));

        Object[] used = Agg.row(itemRepository.usedBetween(periodFrom, periodTo), 2);
        stats.setUsedCount(Agg.count(used[0]));
        stats.setUsedSum(Agg.money(used[1]));
        return stats;
    }

    // ── Вспомогательное ────────────────────────────────────────

    private PartItem requireItem(Long id) {
        return itemRepository.findById(id).orElseThrow(() -> new RuntimeException("Деталь не найдена"));
    }

    private PartLot requireLot(Long id) {
        return lotRepository.findById(id).orElseThrow(() -> new RuntimeException("Лот не найден"));
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank()) return "photo.jpg";
        return name.length() > 200 ? name.substring(name.length() - 200) : name;
    }
}
