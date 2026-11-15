package com.rembyte.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.*;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Сервис резервного копирования и восстановления базы данных FixByte CRM.
 * Использует чистый JDBC — не требует mysqldump на сервере.
 */
@Service
public class DatabaseBackupService {

    private static final int MAX_RESTORE_ATTEMPTS = 2;

    private final DataSource dataSource;

    @Value("${fixbyte.upload.dir:uploads}")
    private String uploadDir = "uploads";

    public DatabaseBackupService(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    // ===== РЕЗЕРВНОЕ КОПИРОВАНИЕ =====

    /** Полный бэкап (совместимость со старым вызовом). */
    public void backupToStream(OutputStream outputStream) throws Exception {
        backupToStream(outputStream, BackupLevel.FULL);
    }

    /** Совместимость: {@code true} → полный, {@code false} → лёгкий. */
    public void backupToStream(OutputStream outputStream, boolean full) throws Exception {
        backupToStream(outputStream, full ? BackupLevel.FULL : BackupLevel.LIGHT);
    }

    public void backupToStream(OutputStream outputStream, BackupLevel level) throws Exception {
        boolean full = level == BackupLevel.FULL;

        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(outputStream), StandardCharsets.UTF_8);
             Connection conn = dataSource.getConnection()) {

            // database.sql — пишем потоково прямо в архив, не собирая весь дамп
            // (включая hex всех фото/видео) в один byte[] в памяти: иначе большой
            // бэкап с сотнями мегабайт вложений валился бы с OutOfMemoryError.
            zip.putNextEntry(new ZipEntry("database.sql"));
            PrintWriter sqlWriter = new PrintWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
            writeDatabaseDump(conn, level, sqlWriter);
            sqlWriter.flush();   // НЕ close(): это закрыло бы весь ZipOutputStream
            zip.closeEntry();

            ZipEntry meta = new ZipEntry("backup-info.txt");
            zip.putNextEntry(meta);
            String metaText = "createdAt=" + LocalDateTime.now() + "\n"
                    + "format=fixbyte-backup-v3\n"
                    + "level=" + level.name().toLowerCase() + "\n"
                    + "includesBlobs=" + full + "\n"
                    + "includesLegacyUploads=" + full + "\n"
                    + "includesMedia=" + full + "\n";
            zip.write(metaText.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            if (full) {
                addUploadsToZip(zip);
                // Вложения дублируются в архив настоящими открываемыми файлами в
                // media/<раздел>/<владелец>/<имя> — чтобы бэкап был самодостаточным
                // и просматриваемым (открыл архив — видно все фото). Восстановление
                // по-прежнему идёт из database.sql; папка media/ при restore
                // игнорируется (данные берутся из дампа, дублей не будет).
                addMediaFilesToZip(conn, zip);
            }
        }
    }

    private void writeDatabaseDump(Connection conn, BackupLevel level, PrintWriter w) throws Exception {
        if (isH2(conn)) {
            // H2 (локальный fallback без MariaDB) не понимает "SHOW CREATE TABLE" —
            // используем встроенный SCRIPT, который сам корректно упорядочивает
            // CREATE TABLE/ALTER TABLE ADD CONSTRAINT и данные.
            writeH2ScriptDump(conn, level, w);
        } else {
            writeMariaDbDump(conn, level, w);
        }
    }

    private boolean isH2(Connection conn) throws SQLException {
        String product = conn.getMetaData().getDatabaseProductName();
        return product != null && product.toUpperCase(Locale.ROOT).contains("H2");
    }

    private void writeH2ScriptDump(Connection conn, BackupLevel level, PrintWriter w) throws Exception {
        boolean light = level == BackupLevel.LIGHT;
        // Лёгкий бэкап: строки таблиц с бинарными колонками (фото/вложения) не выгружаем.
        Set<String> skipInsertTables = new HashSet<>();
        if (light) {
            for (String t : getTables(conn)) {
                if (hasBinaryColumn(conn, t)) {
                    skipInsertTables.add("\"" + t.toUpperCase(Locale.ROOT) + "\"");
                }
            }
        }
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SCRIPT NOPASSWORDS NOSETTINGS DROP")) {

            w.println("-- FixByte CRM — Резервная копия базы данных (H2)");
            w.println("-- Создана: " + LocalDateTime.now());
            if (light) {
                w.println("-- Лёгкий бэкап: строки таблиц с вложениями пропущены");
            }
            w.println("-- ==========================================");
            w.println();
            while (rs.next()) {
                String line = rs.getString(1);
                if (light && line != null && isH2InsertInto(line, skipInsertTables)) {
                    continue;
                }
                w.println(line);
            }
            w.flush();
        }
    }

    /** Строка H2-SCRIPT {@code INSERT INTO "PUBLIC"."ORDER_ATTACHMENTS" ...} для таблицы из набора. */
    private boolean isH2InsertInto(String line, Set<String> quotedTablesUpper) {
        String s = line.trim().toUpperCase(Locale.ROOT);
        if (!s.startsWith("INSERT INTO ")) {
            return false;
        }
        for (String t : quotedTablesUpper) {
            if (s.contains(t)) {
                return true;
            }
        }
        return false;
    }

    void writeMariaDbDump(Connection conn, BackupLevel level, PrintWriter w) throws Exception {
        boolean light = level == BackupLevel.LIGHT;

        w.println("-- FixByte CRM — Резервная копия базы данных");
        w.println("-- Создана: " + LocalDateTime.now());
        w.println("-- ==========================================");
        w.println();
        w.println("SET FOREIGN_KEY_CHECKS = 0;");
        w.println("SET SQL_MODE = 'NO_AUTO_VALUE_ON_ZERO';");
        w.println();

        List<String> tables = getTables(conn);
        for (String table : tables) {
            w.println("-- ── Таблица: `" + table + "` ──");
            w.println("DROP TABLE IF EXISTS `" + table + "`;");

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SHOW CREATE TABLE `" + table + "`")) {
                if (rs.next()) {
                    w.println(rs.getString(2) + ";");
                }
            }
            w.println();

            // Лёгкий бэкап: таблицы с бинарными колонками (фото, вложения) —
            // только структура, без данных.
            if (light && hasBinaryColumn(conn, table)) {
                w.println("-- (лёгкий бэкап: данные пропущены — таблица с бинарными вложениями)");
                w.println();
                continue;
            }

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT * FROM `" + table + "`")) {
                writeRowInserts(rs, table, w);
            }
            w.println();
        }

        w.println("SET FOREIGN_KEY_CHECKS = 1;");
        w.flush();
    }

    /**
     * Пишет {@code INSERT}-ы для всех строк результата {@code rs}.
     * Бинарные колонки (фото/вложения) сериализуются как hex-литерал {@code 0x…}
     * через {@link ResultSet#getBytes(int)} — независимо от того, что вернул бы
     * {@code getObject} у конкретного JDBC-драйвера.
     */
    void writeRowInserts(ResultSet rs, String table, PrintWriter w) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int cols = meta.getColumnCount();

        List<String> columns = new ArrayList<>();
        boolean[] binary = new boolean[cols + 1];
        for (int i = 1; i <= cols; i++) {
            columns.add("`" + meta.getColumnName(i) + "`");
            binary[i] = isBinaryType(meta, i);
        }
        String colList = String.join(", ", columns);

        while (rs.next()) {
            List<String> values = new ArrayList<>(cols);
            for (int i = 1; i <= cols; i++) {
                if (binary[i]) {
                    byte[] b = rs.getBytes(i);
                    values.add(b == null ? "NULL" : (b.length == 0 ? "''" : "0x" + toHex(b)));
                } else {
                    values.add(toSqlValue(rs.getObject(i)));
                }
            }
            w.println("INSERT INTO `" + table + "` (" + colList + ") VALUES (" + String.join(", ", values) + ");");
        }
    }

    private String toSqlValue(Object val) throws SQLException {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (val instanceof Number) {
            return val.toString();
        }
        if (val instanceof byte[] bytes) {
            return bytes.length == 0 ? "''" : "0x" + toHex(bytes);
        }
        if (val instanceof Blob blob) {
            // Читаем через поток: length() у некоторых драйверов возвращает 0/-1
            // для потоковых BLOB, из-за чего фото пропадали из бэкапа.
            try (InputStream is = blob.getBinaryStream()) {
                byte[] bytes = is.readAllBytes();
                return bytes.length == 0 ? "''" : "0x" + toHex(bytes);
            } catch (IOException e) {
                throw new SQLException("Не удалось прочитать BLOB для дампа", e);
            } finally {
                try { blob.free(); } catch (RuntimeException | SQLException ignored) { /* no-op */ }
            }
        }
        return "'" + escapeSql(val.toString()) + "'";
    }

    private String escapeSql(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    private void addUploadsToZip(ZipOutputStream zip) throws IOException {
        Path uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
        if (!Files.exists(uploadRoot) || !Files.isDirectory(uploadRoot)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(uploadRoot)) {
            paths.filter(Files::isRegularFile).forEach(path -> {
                String relative = uploadRoot.relativize(path).toString().replace('\\', '/');
                String entryName = "uploads/" + relative;
                try {
                    zip.putNextEntry(new ZipEntry(entryName));
                    Files.copy(path, zip);
                    zip.closeEntry();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    // ===== Вложения как настоящие файлы (media/) =====

    /** Человекочитаемые имена папок для известных таблиц-вложений. */
    private static final Map<String, String> MEDIA_FOLDERS = Map.of(
            "order_attachments", "orders",
            "part_item_photos", "parts",
            "client_photos", "clients",
            "kanban_card_attachment", "kanban"
    );
    /** Колонки-кандидаты на «оригинальное имя файла» (первая найденная — используется). */
    private static final List<String> NAME_COLUMNS =
            List.of("original_name", "file_name", "filename", "stored_name", "name", "title");
    /** Колонки-кандидаты на content-type. */
    private static final List<String> TYPE_COLUMNS =
            List.of("content_type", "mime_type", "contenttype", "mimetype");

    /**
     * Дублирует все бинарные вложения (BLOB-колонки) в архив настоящими файлами:
     * {@code media/<раздел>/<id-владельца>/<id>_<имя>.<ext>}. Работает без знания
     * схемы: раздел берётся по имени таблицы, владелец — первая колонка вида
     * {@code *_id}, имя/тип — из подходящих колонок, расширение — из имени файла,
     * content-type или сигнатуры байтов.
     */
    private void addMediaFilesToZip(Connection conn, ZipOutputStream zip) throws SQLException, IOException {
        for (String table : getTables(conn)) {
            if (hasBinaryColumn(conn, table)) {
                exportTableMedia(conn, table, zip);
            }
        }
    }

    private void exportTableMedia(Connection conn, String table, ZipOutputStream zip) throws SQLException, IOException {
        String folder = MEDIA_FOLDERS.getOrDefault(table.toLowerCase(Locale.ROOT), table.toLowerCase(Locale.ROOT));

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM `" + table + "`")) {
            ResultSetMetaData meta = rs.getMetaData();
            int cols = meta.getColumnCount();

            List<Integer> binaryCols = new ArrayList<>();
            for (int i = 1; i <= cols; i++) {
                if (isBinaryType(meta, i)) binaryCols.add(i);
            }
            if (binaryCols.isEmpty()) return;

            int idCol = columnIndex(meta, List.of("id"));
            if (idCol == 0) idCol = 1;                 // нет колонки id — берём первую
            int ownerCol = ownerColumnIndex(meta, idCol);
            int nameCol = columnIndex(meta, NAME_COLUMNS);
            int typeCol = columnIndex(meta, TYPE_COLUMNS);
            boolean manyBinary = binaryCols.size() > 1;

            while (rs.next()) {
                String id = String.valueOf(rs.getObject(idCol));
                String owner = ownerCol > 0 ? sanitize(String.valueOf(rs.getObject(ownerCol))) : null;
                String origName = nameCol > 0 ? rs.getString(nameCol) : null;
                String type = typeCol > 0 ? rs.getString(typeCol) : null;

                for (int bc : binaryCols) {
                    byte[] data = rs.getBytes(bc);
                    if (data == null || data.length == 0) continue;

                    String base = stripExtension(sanitize(origName));
                    if (base.isEmpty()) base = "file";
                    String ext = extensionFor(origName, type, data);
                    String colTag = manyBinary ? "_" + meta.getColumnName(bc).toLowerCase(Locale.ROOT) : "";
                    String fileName = id + colTag + "_" + base + ext;

                    StringBuilder path = new StringBuilder("media/").append(folder).append('/');
                    if (owner != null && !owner.isEmpty()) path.append(owner).append('/');
                    path.append(fileName);

                    zip.putNextEntry(new ZipEntry(path.toString()));
                    zip.write(data);
                    zip.closeEntry();
                }
            }
        }
    }

    /** Индекс первой из колонок-кандидатов (без учёта регистра), либо 0. */
    private int columnIndex(ResultSetMetaData meta, List<String> candidates) throws SQLException {
        for (String cand : candidates) {
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                if (cand.equalsIgnoreCase(meta.getColumnName(i))) return i;
            }
        }
        return 0;
    }

    /** Первая колонка вида {@code *_id}, кроме самого PK — это «владелец» (заказ, клиент, …). */
    private int ownerColumnIndex(ResultSetMetaData meta, int idCol) throws SQLException {
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            if (i == idCol) continue;
            String n = meta.getColumnName(i);
            if (n != null && n.toLowerCase(Locale.ROOT).endsWith("_id")) return i;
        }
        return 0;
    }

    /** Безопасное имя для файла/папки внутри архива (без путей, ASCII, без спецсимволов). */
    private String sanitize(String name) {
        if (name == null) return "";
        String n = name.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);       // только имя, без каталогов
        n = n.trim().replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_{2,}", "_");
        if (n.startsWith("_")) n = n.substring(1);
        if (n.length() > 120) n = n.substring(0, 120);
        return n;
    }

    private String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private String extensionFor(String originalName, String contentType, byte[] data) {
        if (originalName != null) {
            int dot = originalName.lastIndexOf('.');
            if (dot >= 0 && dot < originalName.length() - 1) {
                String ext = originalName.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                if (!ext.isEmpty() && ext.length() <= 5) return "." + ext;
            }
        }
        String fromType = extFromContentType(contentType);
        if (fromType != null) return fromType;
        String fromMagic = extFromMagic(data);
        return fromMagic != null ? fromMagic : ".bin";
    }

    private String extFromContentType(String contentType) {
        if (contentType == null) return null;
        switch (contentType.trim().toLowerCase(Locale.ROOT)) {
            case "image/jpeg": case "image/jpg": return ".jpg";
            case "image/png":  return ".png";
            case "image/webp": return ".webp";
            case "image/gif":  return ".gif";
            case "application/pdf": return ".pdf";
            case "video/mp4":  return ".mp4";
            case "video/webm": return ".webm";
            case "video/quicktime": return ".mov";
            default: return null;
        }
    }

    /** Определить тип по сигнатуре (на случай пустого content-type и имени без расширения). */
    private String extFromMagic(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return ".jpg";
        if (d.length >= 4 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return ".png";
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') return ".webp";
        if (d.length >= 4 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F' && d[3] == '8') return ".gif";
        if (d.length >= 4 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F') return ".pdf";
        if (d.length >= 8 && d[4] == 'f' && d[5] == 't' && d[6] == 'y' && d[7] == 'p') return ".mp4";
        return null;
    }

    private List<String> getTables(Connection conn) throws SQLException {
        List<String> list = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW TABLES")) {
            while (rs.next()) list.add(rs.getString(1));
        }
        return list;
    }

    /** Колонка {@code i} — бинарная (BLOB/BINARY/…), т.е. в неё пишутся фото/вложения. */
    private boolean isBinaryType(ResultSetMetaData meta, int i) throws SQLException {
        int type = meta.getColumnType(i);
        if (type == Types.BLOB || type == Types.LONGVARBINARY
                || type == Types.VARBINARY || type == Types.BINARY) {
            return true;
        }
        String typeName = meta.getColumnTypeName(i);
        if (typeName != null) {
            String upper = typeName.toUpperCase(Locale.ROOT);
            return upper.contains("BLOB") || upper.contains("BINARY");
        }
        return false;
    }

    /** Есть ли у таблицы BLOB/BINARY-колонка (в неё складываются фото/вложения). */
    boolean hasBinaryColumn(Connection conn, String table) {
        // MariaDB понимает `backtick`, H2 (LEGACY) — "двойные кавычки"; пробуем оба + без кавычек.
        for (String ref : new String[] { "`" + table + "`", "\"" + table + "\"", table }) {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT * FROM " + ref + " WHERE 1 = 0")) {
                ResultSetMetaData meta = rs.getMetaData();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    if (isBinaryType(meta, i)) {
                        return true;
                    }
                }
                return false; // запрос сработал, бинарных колонок нет
            } catch (SQLException ignored) {
                // не тот стиль кавычек — пробуем следующий
            }
        }
        return false;
    }

    // ===== ВОССТАНОВЛЕНИЕ =====

    public void restoreFromStream(InputStream inputStream) throws Exception {
        try (PushbackInputStream pb = new PushbackInputStream(new BufferedInputStream(inputStream), 4)) {
            byte[] signature = pb.readNBytes(4);
            if (signature.length > 0) {
                pb.unread(signature);
            }

            if (isZipSignature(signature)) {
                restoreFromZip(pb);
            } else {
                restoreSql(pb);
            }
        }
    }

    private boolean isZipSignature(byte[] signature) {
        return signature.length >= 4
                && signature[0] == 'P'
                && signature[1] == 'K'
                && signature[2] == 3
                && signature[3] == 4;
    }

    private void restoreFromZip(InputStream inputStream) throws Exception {
        byte[] sqlBytes = null;
        boolean uploadDirCleaned = false;
        Path uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();

        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(inputStream), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }

                String entryName = entry.getName();
                if ("database.sql".equals(entryName)) {
                    sqlBytes = zip.readAllBytes();
                    zip.closeEntry();
                    continue;
                }

                if (entryName.startsWith("uploads/")) {
                    if (!uploadDirCleaned) {
                        cleanDirectory(uploadRoot);
                        uploadDirCleaned = true;
                    }

                    String relativeName = entryName.substring("uploads/".length());
                    Path target = uploadRoot.resolve(relativeName).normalize();
                    if (!target.startsWith(uploadRoot)) {
                        throw new IOException("Недопустимый путь в архиве: " + entryName);
                    }
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                }

                zip.closeEntry();
            }
        }

        if (sqlBytes == null || sqlBytes.length == 0) {
            throw new IllegalArgumentException("В архиве не найден файл database.sql");
        }
        restoreSql(new ByteArrayInputStream(sqlBytes));
    }

    private void cleanDirectory(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
            return;
        }

        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .filter(path -> !path.equals(dir))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    });
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private void restoreSql(InputStream inputStream) throws Exception {
        String sql = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        // Бэкапы из старых версий (или открытые/пересохранённые сторонним редактором)
        // иногда начинаются с UTF-8 BOM (U+FEFF). String.trim() его не убирает (код
        // символа больше U+0020), поэтому первый же оператор получает невидимый
        // лишний символ перед "SET" — и сервер БД валит его с синтаксической ошибкой,
        // которая выглядит как будто сломан безобидный "SET FOREIGN_KEY_CHECKS = 0".
        if (!sql.isEmpty() && sql.charAt(0) == '﻿') {
            sql = sql.substring(1);
        }
        requireMatchingDialect(sql);
        List<String> statements = splitStatements(sql);

        for (int attempt = 1; attempt <= MAX_RESTORE_ATTEMPTS; attempt++) {
            try {
                executeRestoreStatements(statements);
                return;
            } catch (SQLException ex) {
                if (!isRecoverableRestoreError(ex) || attempt >= MAX_RESTORE_ATTEMPTS) {
                    throw ex;
                }
            }
        }
    }

    /**
     * Бэкапы MariaDB и H2 пишутся в разных диалектах SQL (см. {@link #writeDatabaseDump}:
     * MariaDB — дамп через {@code SHOW CREATE TABLE} с {@code SET FOREIGN_KEY_CHECKS}/
     * {@code ENGINE=InnoDB}; H2 — через встроенный {@code SCRIPT}). Восстановить бэкап
     * с одного движка на другой нельзя — набор статусов/таблиц этого не даёт понять, и
     * без этой проверки восстановление падает где-то в середине дампа с нечитаемой
     * синтаксической ошибкой разбора незнакомых конструкций, которую сложно связать с
     * настоящей причиной (просто используется другая база данных, чем во время бэкапа).
     */
    private void requireMatchingDialect(String sql) throws SQLException {
        boolean dumpIsMariaDb = sql.contains("SET FOREIGN_KEY_CHECKS");
        boolean dumpIsH2 = sql.contains("-- FixByte CRM — Резервная копия базы данных (H2)");
        if (!dumpIsMariaDb && !dumpIsH2) {
            return; // неизвестный формат (например, вручную написанный SQL) — не блокируем
        }

        try (Connection conn = dataSource.getConnection()) {
            boolean targetIsH2 = isH2(conn);
            if (dumpIsMariaDb && targetIsH2) {
                throw new SQLException("Этот бэкап сделан на MariaDB, а сейчас используется встроенная "
                        + "база H2 — формат SQL у них разный, восстановить такой бэкап сюда нельзя. "
                        + "Нужен бэкап, сделанный на той же базе данных, что используется сейчас.");
            }
            if (dumpIsH2 && !targetIsH2) {
                throw new SQLException("Этот бэкап сделан на встроенной базе H2, а сейчас используется "
                        + "MariaDB — формат SQL у них разный, восстановить такой бэкап сюда нельзя. "
                        + "Нужен бэкап, сделанный на той же базе данных, что используется сейчас.");
            }
        }
    }

    private void executeRestoreStatements(List<String> statements) throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            boolean prev = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                int statementIndex = 0;
                for (String stmt : statements) {
                    String trimmed = stmt == null ? "" : stmt.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    statementIndex++;
                    try {
                        st.execute(trimmed);
                    } catch (SQLException sqlEx) {
                        throw new SQLException(
                                "Ошибка выполнения SQL-оператора #" + statementIndex + ": " + sqlEx.getMessage()
                                        + " (оператор: " + previewSql(trimmed) + ")",
                                sqlEx
                        );
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(prev);
            }
        }
    }

    private boolean isRecoverableRestoreError(SQLException ex) {
        if (ex == null) {
            return false;
        }

        if (ex instanceof SQLNonTransientConnectionException
                || ex instanceof SQLTransientConnectionException
                || ex instanceof SQLRecoverableException) {
            return true;
        }

        String sqlState = ex.getSQLState();
        if (sqlState != null && sqlState.startsWith("08")) {
            return true;
        }

        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof SocketException) {
                return true;
            }
            cause = cause.getCause();
        }

        return false;
    }

    private String previewSql(String sql) {
        String normalized = sql.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 160 ? normalized : normalized.substring(0, 160) + "...";
    }

    /**
     * Разбивает SQL-дамп на отдельные операторы, корректно обрабатывая
     * строковые литералы (чтобы ';' внутри INSERT не воспринималась как разделитель).
     */
    private List<String> splitStatements(String sql) {
        List<String> stmts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inString = false;
        char delim = 0;

        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);

            // Пропуск однострочных комментариев
            if (!inString && c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                while (i < sql.length() && sql.charAt(i) != '\n') i++;
                cur.append('\n');
                continue;
            }

            if (inString) {
                cur.append(c);
                // Экранированный символ
                if (c == '\\' && i + 1 < sql.length()) {
                    cur.append(sql.charAt(++i));
                } else if (c == delim) {
                    inString = false;
                }
            } else if (c == '\'' || c == '"' || c == '`') {
                inString = true;
                delim = c;
                cur.append(c);
            } else if (c == ';') {
                String s = cur.toString().trim();
                if (!s.isEmpty()) stmts.add(s);
                cur = new StringBuilder();
            } else {
                cur.append(c);
            }
        }
        String last = cur.toString().trim();
        if (!last.isEmpty()) stmts.add(last);
        return stmts;
    }
}

