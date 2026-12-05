package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.model.DataSourceDef;
import com.dati.datasource.domain.model.TableDef;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.SearchMetadataArgs;
import com.dati.mcp.server.pojo.SearchHit;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.model.TermDef;
import com.dati.semantic.domain.service.SemanticSearchService;
import com.dati.semantic.domain.service.SemanticSearchService.SearchResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Component
public class SearchMetadataExecutor implements ToolExecutor {

    private final McpServiceDataScopeService dataScopeService;
    private final SemanticSearchService semanticSearchService;
    private final RowPolicyService rowPolicyService;

    public SearchMetadataExecutor(McpServiceDataScopeService dataScopeService,
                                   SemanticSearchService semanticSearchService,
                                   RowPolicyService rowPolicyService) {
        this.dataScopeService = dataScopeService;
        this.semanticSearchService = semanticSearchService;
        this.rowPolicyService = rowPolicyService;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.SEARCH_METADATA;
    }

    @Override
    public ToolTestData execute(ToolExecutionContext ctx) {
        SearchMetadataArgs args = ctx.args(SearchMetadataArgs.class);
        List<String> keywords = args.keywords();

        if (ctx.scopeItems().isEmpty())
            return new SearchHit(keywords, List.of(), List.of());

        Set<String> dsIds = dataScopeService.getResolvedDataSourceIds(ctx.serviceId());
        List<String> subjectIds = ctx.scopeItems().stream()
                .filter(s -> s.getScopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceDataScope::getReferenceId)
                .distinct()
                .toList();

        SearchResult result = semanticSearchService.search(
                keywords, new ArrayList<>(dsIds), subjectIds);

        List<DataSourceDef> dataSources = result.dataSources().stream()
                .map(g -> new DataSourceDef(g.dataSourceId(), g.dataSourceName(),
                        g.dbType(), g.defaultSchema(), g.description(),
                        g.tables().stream()
                                .map(tm -> new TableDef(tm.tableName(), tm.schema(),
                                        tm.description(), tm.aliases(), tm.columns()))
                                .map(table -> hideSamples(g.dataSourceId(), g.defaultSchema(), table))
                                .toList()))
                .toList();

        List<TermDef> terms = result.terms().stream()
                .map(t -> new TermDef(t.name(), t.description(), t.subjectName()))
                .toList();

        return new SearchHit(keywords, dataSources, terms);
    }

    private TableDef hideSamples(String dataSourceId, String defaultSchema, TableDef definition) {
        String schema = definition.schema() != null ? definition.schema() : defaultSchema;
        if (!rowPolicyService.hasEnabledPolicy(dataSourceId, schema, definition.table())) {
            return definition;
        }
        List<ColumnDef> columns = definition.columns() == null ? null
                : definition.columns().stream()
                        .map(column -> new ColumnDef(column.name(), column.type(), column.comment(),
                                column.aliases(), List.of()))
                        .toList();
        return new TableDef(definition.table(), definition.schema(), definition.description(),
                definition.aliases(), columns);
    }
}
