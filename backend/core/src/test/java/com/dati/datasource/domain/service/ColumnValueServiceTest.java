package com.dati.datasource.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.pojo.PageReq;
import com.dati.config.ColumnValueConfig;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.service.SemanticIndexService;
import com.dati.semantic.repository.po.EntityReference;
import com.dati.semantic.repository.po.SemanticSearchDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ColumnValueService unit tests")
class ColumnValueServiceTest {

    @Mock
    private ColumnInfoDAO columnInfoDAO;

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private JdbcMetaService jdbcMetaService;

    @Mock
    private SemanticIndexService semanticIndexService;

    @Mock
    private com.dati.permission.domain.service.PermissionService permissionService;

    @Mock
    private RowPolicyService rowPolicyService;

    @Captor
    private ArgumentCaptor<List<SemanticSearchDocument>> captor;

    private ColumnValueService columnValueService;

    private ColumnInfoPO testColumnPO;

    private TableInfoPO testTablePO;

    @BeforeEach
    void setUp() {
        ColumnValueConfig columnValueConfig = new ColumnValueConfig();
        columnValueConfig.setColumnValueSampleLimit(1000);
        columnValueConfig.setColumnValueLengthLimit(256);

        columnValueService = new ColumnValueService(
                columnInfoDAO, tableInfoDAO, jdbcMetaService, semanticIndexService, columnValueConfig,
                permissionService, rowPolicyService);

        testColumnPO = new ColumnInfoPO();
        testColumnPO.setId("col1");
        testColumnPO.setTableId("table1");
        testColumnPO.setName("status");

        testTablePO = new TableInfoPO();
        testTablePO.setId("table1");
        testTablePO.setDataSourceId("ds1");
        testTablePO.setName("users");

        org.mockito.Mockito.lenient().when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
        org.mockito.Mockito.lenient().when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));
    }

    private SemanticSearchDocument createValueDoc(String id, List<String> keywords) {
        return SemanticSearchDocument.builder()
                .id(id)
                .type(SemanticEntityType.FIELD_VALUE)
                .keywords(keywords)
                .entity(EntityReference.builder()
                        .tableId("table1")
                        .field("status")
                        .build())
                .build();
    }

    @Nested
    @DisplayName("extractValues")
    class ExtractValuesTests {

        @Test
        @DisplayName("normal flow: extracts multiple distinct values and creates ES documents")
        void extractValues_normalCase() throws SQLException {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));
            when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
                    .thenReturn(List.of(
                            Map.of("status", "active"),
                            Map.of("status", "inactive")
                    ));

            columnValueService.extractValues("ds1", "table1", "col1", false);

            verify(semanticIndexService).saveBatch(captor.capture());
            List<SemanticSearchDocument> saved = captor.getValue();

            assertThat(saved).hasSize(2);
            assertThat(saved.get(0).getKeywords()).containsExactly("active");
            assertThat(saved.get(1).getKeywords()).containsExactly("inactive");
        }

        @Test
        @DisplayName("skips null values")
        void extractValues_skipsNullValues() throws SQLException {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));
            Map<String, Object> row1 = new HashMap<>();
            row1.put("status", "active");
            Map<String, Object> row2 = new HashMap<>();
            row2.put("status", null);
            when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
                    .thenReturn(List.of(row1, row2));

            columnValueService.extractValues("ds1", "table1", "col1", false);

            verify(semanticIndexService).saveBatch(captor.capture());
            assertThat(captor.getValue()).hasSize(1);
        }

        @Test
        @DisplayName("long value truncation: values over 256 chars are truncated")
        void extractValues_truncatesLongValues() throws SQLException {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));
            String longValue = "a".repeat(300);
            when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
                    .thenReturn(List.of(Map.of("status", longValue)));

            columnValueService.extractValues("ds1", "table1", "col1", false);

            verify(semanticIndexService).saveBatch(captor.capture());
            assertThat(captor.getValue().getFirst().getKeywords().getFirst()).hasSize(256);
        }

        @Test
        @DisplayName("overwrite mode: deletes existing values before extraction")
        void extractValues_overwriteMode() throws SQLException {
            SemanticSearchDocument existingDoc = createValueDoc("existing_id", List.of("old_value"));
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(semanticIndexService.findByTableFieldAndType("table1", "status", SemanticEntityType.FIELD_VALUE))
                    .thenReturn(List.of(existingDoc));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));
            when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
                    .thenReturn(List.of(Map.of("status", "new_value")));

            columnValueService.extractValues("ds1", "table1", "col1", true);

            verify(semanticIndexService).deleteById("existing_id");
            verify(semanticIndexService).saveBatch(anyList());
        }

        @Test
        @DisplayName("throws DS_TABLE_NOT_FOUND when datasourceId does not match the column's table")
        void extractValues_mismatchedDatasource_throwsTableNotFound() {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO)); // testTablePO has datasourceId="ds1"

            DatiException ex = assertThrows(DatiException.class, () ->
                    columnValueService.extractValues("ds_wrong", "table1", "col1", false)
            );
            assertThat(ex.getCode()).isEqualTo(com.dati.base.exception.ErrorCode.DS_TABLE_NOT_FOUND);
        }

        @Test
        @DisplayName("throws DS_COLUMN_NOT_FOUND when the column does not exist")
        void extractValues_columnNotFound_throwsColumnNotFound() {
            when(columnInfoDAO.findById("invalid")).thenReturn(Optional.empty());

            DatiException ex = assertThrows(DatiException.class, () ->
                    columnValueService.extractValues("ds1", "table1", "invalid", false)
            );
            assertThat(ex.getCode()).isEqualTo(com.dati.base.exception.ErrorCode.DS_COLUMN_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("saveValues")
    class SaveValuesTests {

        @Test
        @DisplayName("add value: creates new ES document, keywords include value and synonyms")
        void saveValues_addNewValue() {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));

            ColumnValueService.ValueItem newItem = new ColumnValueService.ValueItem();
            newItem.setId(null);
            newItem.setValue("北京");
            newItem.setSynonyms(List.of("帝都", "北漂之城"));

            columnValueService.saveValues("ds1", "table1", "col1", List.of(newItem), null);

            verify(semanticIndexService).saveBatch(captor.capture());
            List<SemanticSearchDocument> saved = captor.getValue();

            assertThat(saved).hasSize(1);
            assertThat(saved.getFirst().getKeywords()).containsExactly("北京", "帝都", "北漂之城");
        }

        @Test
        @DisplayName("delete values: calls deleteById with deletedIds")
        void saveValues_deleteValues() {
            columnValueService.saveValues("ds1", "table1", "col1", null, List.of("id1", "id2"));

            verify(semanticIndexService).deleteById("id1");
            verify(semanticIndexService).deleteById("id2");
            verify(semanticIndexService, never()).saveBatch(anyList());
        }

        @Test
        @DisplayName("mixed scenario: deletes old values and adds new values together")
        void saveValues_mixedOperations() {
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));
            when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(testTablePO));

            ColumnValueService.ValueItem newItem = new ColumnValueService.ValueItem();
            newItem.setId(null);
            newItem.setValue("广州");
            newItem.setSynonyms(List.of());

            columnValueService.saveValues("ds1", "table1", "col1", List.of(newItem), List.of("id_to_delete"));

            verify(semanticIndexService).deleteById("id_to_delete");
            verify(semanticIndexService).saveBatch(anyList());
        }

        @Test
        @DisplayName("no-op: values and deletedIds both empty, nothing happens")
        void saveValues_emptyInput() {
            columnValueService.saveValues("ds1", "table1", "col1", null, null);

            verify(semanticIndexService, never()).saveBatch(anyList());
            verify(semanticIndexService, never()).deleteById(anyString());
        }

        @Test
        @DisplayName("throws DS_COLUMN_NOT_FOUND when columnId not found")
        void saveValues_columnNotFound_throwsColumnNotFound() {
            when(columnInfoDAO.findById("invalid")).thenReturn(Optional.empty());

            DatiException ex = assertThrows(DatiException.class, () ->
                    columnValueService.saveValues("ds1", "table1", "invalid", null, null)
            );
            assertThat(ex.getCode()).isEqualTo(com.dati.base.exception.ErrorCode.DS_COLUMN_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("getValues")
    class GetValuesTests {

        @Test
        @DisplayName("normal return: paged structure, parses keywords for values and synonyms")
        void getValues_normal() {
            SemanticSearchDocument doc1 = createValueDoc("doc1", List.of("北京", "帝都"));
            SemanticSearchDocument doc2 = createValueDoc("doc2", List.of("上海"));

            when(semanticIndexService.findByTableFieldAndTypePaginated(
                    eq("table1"), eq("status"), eq(SemanticEntityType.FIELD_VALUE), isNull(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(doc1, doc2), PageRequest.of(0, 10), 2));
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));

            Page<ColumnValueService.ValueItem> result = columnValueService.getValues("ds1", "table1", "col1", new PageReq(), null);

            assertThat(result.getTotalElements()).isEqualTo(2);
            assertThat(result.getContent()).hasSize(2);

            ColumnValueService.ValueItem first = result.getContent().getFirst();
            assertThat(first.getId()).isEqualTo("doc1");
            assertThat(first.getValue()).isEqualTo("北京");
            assertThat(first.getSynonyms()).containsExactly("帝都");

            ColumnValueService.ValueItem second = result.getContent().get(1);
            assertThat(second.getId()).isEqualTo("doc2");
            assertThat(second.getValue()).isEqualTo("上海");
            assertThat(second.getSynonyms()).isEmpty();
        }

        @Test
        @DisplayName("returns an empty page for a protected table without EDIT permission")
        void getValues_protectedTableWithoutEditReturnsEmpty() {
            testTablePO.setSchema("public");
            when(rowPolicyService.hasEnabledPolicy("ds1", "public", "users")).thenReturn(true);
            lenient().doThrow(new DatiException(com.dati.base.exception.ErrorCode.PERMISSION_DENIED))
                    .when(permissionService).requireDataSource("ds1",
                            com.dati.permission.domain.model.Permission.EDIT);

            Page<ColumnValueService.ValueItem> result = columnValueService.getValues(
                    "ds1", "table1", "col1", new PageReq(), null);

            assertThat(result.getContent()).isEmpty();
            verify(semanticIndexService, never()).findByTableFieldAndTypePaginated(
                    anyString(), anyString(), any(), any(), any());
        }

        @Test
        @DisplayName("returns values for a protected table when the user can EDIT")
        void getValues_protectedTableWithEditReturnsValues() {
            testTablePO.setSchema("public");
            when(rowPolicyService.hasEnabledPolicy("ds1", "public", "users")).thenReturn(true);
            SemanticSearchDocument doc = createValueDoc("doc1", List.of("北京"));
            when(semanticIndexService.findByTableFieldAndTypePaginated(
                    eq("table1"), eq("status"), eq(SemanticEntityType.FIELD_VALUE), isNull(), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(doc), PageRequest.of(0, 10), 1));

            Page<ColumnValueService.ValueItem> result = columnValueService.getValues(
                    "ds1", "table1", "col1", new PageReq(), null);

            assertThat(result.getContent()).hasSize(1);
            assertThat(result.getContent().getFirst().getValue()).isEqualTo("北京");
        }

        @Test
        @DisplayName("throws DS_COLUMN_NOT_FOUND when columnId not found")
        void getValues_columnNotFound() {
            when(columnInfoDAO.findById("invalid")).thenReturn(Optional.empty());

            DatiException ex = assertThrows(DatiException.class, () ->
                    columnValueService.getValues("ds1", "table1", "invalid", new PageReq(), null)
            );
            assertThat(ex.getCode()).isEqualTo(com.dati.base.exception.ErrorCode.DS_COLUMN_NOT_FOUND);
        }

        @Test
        @DisplayName("pagination + search: verifies parameters are passed correctly")
        void getValues_withPaginationAndKeyword() {
            PageReq pageReq = new PageReq();
            pageReq.setPage(2);
            pageReq.setSize(20);

            when(semanticIndexService.findByTableFieldAndTypePaginated(
                    eq("table1"), eq("status"), eq(SemanticEntityType.FIELD_VALUE), eq("北京"), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(1, 20), 0));
            when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(testColumnPO));

            columnValueService.getValues("ds1", "table1", "col1", pageReq, "北京");

            verify(semanticIndexService).findByTableFieldAndTypePaginated(
                    eq("table1"), eq("status"), eq(SemanticEntityType.FIELD_VALUE), eq("北京"),
                    argThat(pageable -> pageable.getPageNumber() == 1 && pageable.getPageSize() == 20)
            );
        }
    }
}
