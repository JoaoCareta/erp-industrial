package erp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.ObjectMapper
import java.io.File

@SpringBootTest
class ContractTest @Autowired constructor(
    @Qualifier("requestMappingHandlerMapping") val mappings: RequestMappingHandlerMapping,
    val json: ObjectMapper,
) {
    @Test fun openApiMatchesHandlers() {
        val contract = json.readTree(File("docs/openapi.json"))
        for (ref in contract.findValues("\$ref")) {
            val target = ref.stringValue()
            if (target.startsWith("#/")) {
                assertFalse(contract.at(target.substring(1)).isMissingNode, "Referência OpenAPI ausente: $target")
            }
        }
        val paths = contract["paths"]
        val expected = paths.propertyNames().flatMap { path -> paths[path].propertyNames().map { "$it $path" } }.toSet()
        val actual = mappings.handlerMethods.keys.flatMap { info ->
            info.patternValues.filter { it.startsWith("/api/") }.flatMap { path ->
                info.methodsCondition.methods.map { "${it.name.lowercase()} $path" }
            }
        }.toSet()
        assertEquals(expected, actual)
    }

    @Test fun directoryRequestsAndProjectedResponsesRemainDistinct() {
        val contract = json.readTree(File("docs/openapi.json"))
        val schemas = contract["components"]["schemas"]
        assertEquals(true, schemas["CreateDirectoryPerson"]["properties"]["temporaryPassword"]["writeOnly"].booleanValue())
        val update = schemas["UpdateDirectoryPerson"]
        val password = update["properties"]["temporaryPassword"]
        assertEquals(true, password["writeOnly"].booleanValue())
        assertEquals(12, password["minLength"].intValue())
        assertEquals(128, password["maxLength"].intValue())
        assertFalse(update["required"].any { it.stringValue() == "temporaryPassword" })
        assertEquals(null, schemas["DirectoryPerson"]["properties"]["temporaryPassword"])
        assertEquals(true, schemas["Sale"]["properties"]["total"]["nullable"].booleanValue())
        assertFalse(schemas["StageReport"]["required"].any { it.stringValue() == "actor" })
        assertFalse(schemas["Purchase"]["required"].any { it.stringValue() == "amount" })
        val paths = contract["paths"]
        assertEquals(
            "BoardPreview",
            paths["/api/units/{plant}/user-administration/people/{id}/preview"]["get"]["responses"]["200"]
                ["content"]["application/json"]["schema"]["\$ref"].stringValue().substringAfterLast('/'),
        )
        assertEquals(
            "board",
            paths["/api/units/{plant}/production-orders/{id}/reports/{requestId}"]["put"]["parameters"]
                .single { it["name"].stringValue() == "view" }["schema"]["default"].stringValue(),
        )
    }
}
