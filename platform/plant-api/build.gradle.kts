// O contrato da Fábrica que o Acesso e os contextos do ERP usam: setores, parâmetros e horário de trabalho. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
}
