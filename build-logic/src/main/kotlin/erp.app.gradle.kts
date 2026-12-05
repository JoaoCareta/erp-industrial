// O módulo que sobe a aplicação: deploy_release.py e upload_release.py exigem bin/erp-industrial e lib/erp-industrial.jar.
plugins {
    id("erp.spring")
    application
}

application {
    mainClass.set("erp.ApplicationKt")
    applicationName = "erp-industrial"
}
base.archivesName.set("erp-industrial")
