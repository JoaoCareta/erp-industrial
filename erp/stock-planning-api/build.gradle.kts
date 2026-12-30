// O contrato do Estoque que só o Planejamento usa: os saldos de peças e de materiais com o consumo da janela. Sem Spring.
plugins { id("erp.kotlin") }

dependencies {
    api(project(":platform:kernel"))
}
