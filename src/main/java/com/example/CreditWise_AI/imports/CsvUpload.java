package com.example.CreditWise_AI.imports;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.InputStreamSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class CsvUpload {
    private static final int MAX_ROWS = 5000;
    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(false).get();

    private CsvUpload() {}

    public static List<Row> read(InputStreamSource file, Set<String> required, Set<String> optional) {
        var rows = new ArrayList<Row>();
        try (var reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8.newDecoder()))) {
            reader.mark(1);
            if (reader.read() != '\uFEFF') {
                reader.reset();
            }
            try (var parser = FORMAT.parse(reader)) {
                var records = parser.iterator();
                if (!records.hasNext()) {
                    throw badRequest("The file is empty. Download the template and add rows.");
                }
                var columns = columns(records.next(), required, optional);
                while (records.hasNext()) {
                    CSVRecord record = records.next();
                    if (record.stream().allMatch(String::isBlank)) {
                        continue;
                    }
                    if (rows.size() == MAX_ROWS) {
                        throw badRequest("A CSV can contain at most 5,000 rows.");
                    }
                    rows.add(new Row(record, columns));
                }
            }
        } catch (IOException | UncheckedIOException exception) {
            throw badRequest("The file could not be read as UTF-8 CSV. Check its encoding and quotation marks.");
        }
        if (rows.isEmpty()) {
            throw badRequest("The file has a header but no data rows.");
        }
        return rows;
    }

    private static Map<String, Integer> columns(CSVRecord header, Set<String> required, Set<String> optional) {
        var columns = new HashMap<String, Integer>();
        for (int index = 0; index < header.size(); index++) {
            String name = header.get(index).strip().toLowerCase(Locale.ROOT);
            if ((!required.contains(name) && !optional.contains(name)) || columns.putIfAbsent(name, index) != null) {
                throw badRequest("The CSV contains an unknown or repeated column. Use the import template.");
            }
        }
        if (!columns.keySet().containsAll(required)) {
            throw badRequest("Missing required columns. Use the import template.");
        }
        return columns;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public record Row(CSVRecord record, Map<String, Integer> columns) {
        public long number() {
            return record.getRecordNumber();
        }

        public boolean hasExpectedColumnCount() {
            return record.size() == columns.size();
        }

        public String field(String name) {
            Integer index = columns.get(name);
            return index == null || index >= record.size() ? "" : record.get(index).strip();
        }
    }
}
