# 0005: `PlantId` e `GroupId` em todas as assinaturas

Data: 02/12/2026. Situação: aceita.

## Contexto

Fábrica e grupo eram `String` em mais de duzentas assinaturas de `application` e `domain`. Nada impedia passar o grupo onde se esperava a fábrica, ou um texto qualquer. O contexto Access já usava `PlantId`; os demais convertiam de volta com `access.plant.value` no controller.

## Decisão

- `erp.shared.kernel.PlantId` e `GroupId` (`@JvmInline value class`) são o tipo da fábrica e do grupo em toda assinatura de `api`, `domain`, `application` e `adapters/persistence`.
- `String` aparece só em dois lugares:
  - no adaptador web, em `@PathVariable plant: String`, convertido na hora com `PlantId(plant)`; handlers com `PlantAccess` usam `access.plant` direto;
  - no SQL, como argumento `plant.value`. O `JdbcTemplate` recebe `Object`, então passar o `PlantId` inteiro compila e só falha na execução: o argumento é sempre `.value`.
- `toString()` devolve o valor, para mensagens e trilhas de auditoria (`"$plant/$id"`).

## Consequências

- Trocar fábrica por grupo, ou esquecer a conversão, vira erro de compilação.
- Na JVM a `value class` é uma `String` e o método ganha nome alterado; por isso a regra não é verificável por ArchUnit e fica em `BoundariesTest.plantTravelsAsPlantId`, que lê o código-fonte.
- Um repositório novo precisa lembrar do `.value` no SQL. Os testes de integração com MariaDB cobrem esse engano; não há verificação estática.
- O mesmo caminho vale para os próximos tipos do kernel (`Quantity`, `Money`): tipo por dentro, texto decimal só na borda HTTP.
