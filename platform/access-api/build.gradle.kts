// O contrato do Acesso que os contextos do ERP usam: permissões, unidades e quem age. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
}
