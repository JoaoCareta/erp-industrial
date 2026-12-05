package erp

import erp.harness.RepoFiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.ObjectMapper

@SpringBootTest
class ContractTest @Autowired constructor(
    @Qualifier("requestMappingHandlerMapping") val mappings: RequestMappingHandlerMapping,
    val json: ObjectMapper,
) {
    @Test fun openApiMatchesHandlers() {
        val contract = json.readTree(RepoFiles.doc("openapi.json"))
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

    /** B19 a B22: estas rotas declaram só as respostas que produzem. */
    @Test fun declaredResponsesAreTheOnesTheRoutesProduce() {
        val paths = json.readTree(RepoFiles.doc("openapi.json"))["paths"]
        fun codes(path: String) = paths[path]["get"]["responses"].propertyNames().toSet()
        assertEquals(setOf("200", "401", "403"), codes("/api/me/context"))
        assertEquals(setOf("200", "401", "403"), codes("/api/units/{plant}/sectors/{sector}/team"))
        assertEquals(setOf("200", "503"), codes("/api/ready"))
        assertEquals(setOf("200", "401"), codes("/api/ready/detail"))
    }

    @Test fun directoryRequestsAndProjectedResponsesRemainDistinct() {
        val contract = json.readTree(RepoFiles.doc("openapi.json"))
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
        // O apontamento só existe no Kanban: a rota não escolhe tela (C2).
        assertFalse(
            paths["/api/units/{plant}/production-orders/{id}/reports/{requestId}"]["put"]["parameters"]
                .any { it["name"].stringValue() == "view" },
        )
    }
}
