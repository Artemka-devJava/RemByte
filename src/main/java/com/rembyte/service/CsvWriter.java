package com.rembyte.service;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * CSV для Excel с русской локалью: UTF-8 с BOM (иначе кириллица — кракозябры),
 * разделитель «;», десятичная запятая, переводы строк CRLF.
 * <p>
 * Защита от CSV-инъекций: значение, начинающееся с {@code =}, {@code @}, табуляции
 * или {@code +}/{@code -} не перед цифрой, экранируется апострофом — иначе имя
 * клиента вида {@code =HYPERLINK(...)} выполнилось бы в Excel как формула.
 * Телефоны «+7 …» и отрицательные числа не трогаются.
 */
public final class CsvWriter {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final StringBuilder sb = new StringBuilder();

    public CsvWriter row(Object... values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(';');
            sb.append(cell(values[i]));
        }
        sb.append("\r\n");
        return this;
    }

    public CsvWriter row(List<?> values) {
        return row(values.toArray());
    }

    public CsvWriter blank() {
        sb.append("\r\n");
        return this;
    }

    public byte[] toBytes() {
        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 3);
        out.writeBytes(BOM);
        out.writeBytes(body);
        return out.toByteArray();
    }

    static String cell(Object v) {
        if (v == null) return "";
        String s;
        if (v instanceof BigDecimal b) {
            s = b.toPlainString().replace('.', ',');
        } else if (v instanceof LocalDateTime t) {
            s = t.format(DATE_TIME);
        } else if (v instanceof LocalDate d) {
            s = d.format(DATE);
        } else if (v instanceof Boolean b) {
            s = b ? "да" : "нет";
        } else {
            s = neutralize(v.toString());
        }
        if (s.indexOf(';') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            s = '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }

    static String neutralize(String s) {
        if (s.isEmpty()) return s;
        char c = s.charAt(0);
        boolean risky = c == '=' || c == '@' || c == '\t' || c == '\r'
                || ((c == '+' || c == '-') && (s.length() == 1 || !isPhoneOrNumberTail(s.charAt(1))));
        return risky ? "'" + s : s;
    }

    private static boolean isPhoneOrNumberTail(char c) {
        return Character.isDigit(c) || c == ' ' || c == '(';
    }
}
