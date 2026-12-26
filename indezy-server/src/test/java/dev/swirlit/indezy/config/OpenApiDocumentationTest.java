package dev.swirlit.indezy.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiDocumentationTest {

    @Test
    void handlesEmptyOpenApiMissingExampleSchemasAndExistingErrorResponses() {
        OpenApiDocumentation docs = new OpenApiDocumentation(new JsonMapper());

        // Null components, null paths, and example schemas absent from components
        OpenAPI empty = new OpenAPI();
        docs.customise(empty);
        assertThat(empty.getComponents()).isNotNull();
        assertThat(empty.getComponents().getSchemas()).containsKey(OpenApiDocumentation.ERROR_SCHEMA);

        // Operation already declaring a 401 response keeps its existing entry
        Operation existing = new Operation().responses(
            new ApiResponses().addApiResponse("401", new ApiResponse().description("Custom 401")));
        OpenAPI withExisting = new OpenAPI().paths(new Paths().addPathItem("/api/projects", new PathItem().get(existing)));
        docs.customise(withExisting);
        assertThat(existing.getResponses().get("401").getDescription()).isEqualTo("Custom 401");
        assertThat(existing.getResponses()).containsKey("403");
    }
}
