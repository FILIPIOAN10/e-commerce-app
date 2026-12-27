package com.ecommerce.project.service.impl;

import com.ecommerce.project.repository.CategoryRepository;
import com.ecommerce.project.repository.ProductRepository;
import com.ecommerce.project.service.stock.StockLedgerService;
import com.ecommerce.project.util.AuthUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The summary lists at most 20 failed rows but must count all of them. It used to
 * count the list, truncation note included, so 22 or 500 failed rows both read
 * "21 row(s) failed".
 */
@DisplayName("Product CSV import summary")
class ProductImportSummaryTest {

    // Rows that are too short never reach the repositories.
    private final ProductImportServiceImpl importService = new ProductImportServiceImpl(
            mock(ProductRepository.class), mock(CategoryRepository.class), mock(AuthUtil.class), mock(StockLedgerService.class));

    @Test
    @DisplayName("counts every failed row, also those it does not list")
    void countsRowsBeyondTheListedOnes() {
        assertThat(importShortRows(22))
                .startsWith("Imported 0 products; 22 row(s) failed: line 2: row has 2 columns, expected 8; ")
                .contains("; line 21: ")
                .doesNotContain("line 22: ")
                .endsWith("; … further failures truncated");
        assertThat(importShortRows(500)).startsWith("Imported 0 products; 500 row(s) failed: ");
    }

    @Test
    @DisplayName("one row over the limit is already truncated")
    void truncatesFromTheFirstRowOverTheLimit() {
        assertThat(importShortRows(21))
                .startsWith("Imported 0 products; 21 row(s) failed: ")
                .endsWith("; … further failures truncated");
    }

    @Test
    @DisplayName("lists all failures up to the limit without a truncation note")
    void listsEverythingUpToTheLimit() {
        assertThat(importShortRows(20))
                .startsWith("Imported 0 products; 20 row(s) failed: ")
                .endsWith("; line 21: row has 2 columns, expected 8");
        assertThat(importShortRows(0)).isEqualTo("Imported 0 products");
    }

    private String importShortRows(int count) {
        String csv = "name,description,price,discount,quantity,image,tags,category\n" + "bad,row\n".repeat(count);
        return importService.importProducts(new MockMultipartFile(
                "file", "products.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)));
    }
}
