# Documentação oficial por tópico

Cada recurso que o projeto usa, com a página oficial dele, na versão instalada quando o site a publica. Conferido em 28/12/2026, pelo Context7 e pelas páginas. A versão de cada dependência está no [catálogo](versoes.md).

**Quando usar.** Em toda mudança, antes de escrever: `python scripts/documentation.py --base origin/master` lista os tópicos que o diff usa, e o PR anota o que cada página confirmou ([ADR 0030](adr/0030-documentacao-oficial-em-cada-mudanca.md)).

**Como ler uma linha.** `Tópico - link · padrões`. O padrão diz ao script onde o tópico aparece: nome importado (inteiro ou o começo), `arquivo:` e um caminho, ou `texto:` e um trecho. Tópico sem padrão é só referência: nenhum texto o distingue no código, e o PR não o cobra.

**No Context7**, use estes IDs direto em `query-docs`; para os outros, `resolve-library-id`:

| Assunto | ID |
|---|---|
| Kotlin | `/jetbrains/kotlin-web-site` |
| Java (JDK) | `/websites/oracle_en_java_javase_api` |
| Gradle | `/gradle/gradle` |
| Spring Framework | `/websites/spring_io_spring-framework_reference` |
| Spring Boot | `/websites/spring_io_spring-boot` |
| Spring Security | `/websites/spring_io_spring-security_reference` |
| React | `/reactjs/react.dev` |
| Plataforma web (MDN) | `/mdn/content` |
| Vite | `/vitejs/vite` |
| keycloak-js | `/keycloak/keycloak-js` |
| JUnit | `/junit-team/junit-framework` |
| Vitest | `/vitest-dev/vitest` |
| Testing Library | `/testing-library/testing-library-docs` |
| Playwright | `/websites/playwright_dev` |
| Python | `/python/cpython` |

## Kotlin, JDK, Gradle e scripts

- Kotlin: Value classes - <https://kotlinlang.org/docs/inline-classes.html> · `texto:@JvmInline` `texto:value class`
- Kotlin: Modificadores de visibilidade - <https://kotlinlang.org/docs/visibility-modifiers.html> · `texto:internal constructor`
- Kotlin: Data classes - <https://kotlinlang.org/docs/data-classes.html>
- Kotlin: Sealed classes e interfaces - <https://kotlinlang.org/docs/sealed-classes.html> · `texto:sealed interface` `texto:sealed class`
- Kotlin: Fun interfaces - <https://kotlinlang.org/docs/fun-interfaces.html> · `texto:fun interface`
- Kotlin: Null safety - <https://kotlinlang.org/docs/null-safety.html>
- Kotlin: checkNotNull - <https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/check-not-null.html> · `texto:checkNotNull(`
- Kotlin: Interop com Java e JSpecify - <https://kotlinlang.org/docs/java-interop.html>
- Kotlin: runCatching - <https://kotlinlang.org/api/core/kotlin-stdlib/kotlin/run-catching.html> · `texto:runCatching`
- Kotlin: Exceções e Nothing - <https://kotlinlang.org/docs/exceptions.html>
- Kotlin: Coleções - <https://kotlinlang.org/docs/collections-overview.html>
- Kotlin: Funções de escopo - <https://kotlinlang.org/docs/scope-functions.html>
- Kotlin: Funções inline e reified - <https://kotlinlang.org/docs/inline-functions.html> · `texto:inline fun` `texto:reified`
- Kotlin: Sobrecarga de operadores - <https://kotlinlang.org/docs/operator-overloading.html> · `texto:operator fun`
- Kotlin: Propriedades delegadas (lazy) - <https://kotlinlang.org/docs/delegated-properties.html> · `texto:by lazy`
- Kotlin: Object e companion - <https://kotlinlang.org/docs/object-declarations.html>
- Kotlin: Optional.getOrNull - <https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.jvm.optionals/get-or-null.html> · `kotlin.jvm.optionals`
- Kotlin: Regex - <https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.text/-regex/> · `texto:Regex(`
- Kotlin: Plugin all-open / kotlin-spring - <https://kotlinlang.org/docs/all-open-plugin.html>
- Kotlin: Reflexão do Kotlin - <https://kotlinlang.org/docs/reflection.html> · `kotlin.reflect`
- Kotlin: Opções do compilador no Gradle - <https://kotlinlang.org/docs/gradle-compiler-options.html> · `texto:org.jetbrains.kotlin.gradle.dsl.JvmTarget` `texto:compilerOptions`
- Kotlin: Referência do compilador (-Xjdk-release) - <https://kotlinlang.org/docs/compiler-reference.html> · `texto:jvmTarget` `texto:-Xjdk-release`
- Compatibilidade Kotlin x Gradle - <https://kotlinlang.org/docs/gradle-configure-project.html> · `arquivo:gradle/libs.versions.toml`
- Java: Clock - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Clock.html> · `java.time.Clock`
- Java: Instant - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Instant.html> · `java.time.Instant`
- Java: LocalDate - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDate.html> · `java.time.LocalDate`
- Java: LocalDateTime - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalDateTime.html> · `java.time.LocalDateTime`
- Java: OffsetDateTime - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/OffsetDateTime.html> · `java.time.OffsetDateTime`
- Java: ZoneId - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneId.html> · `java.time.ZoneId`
- Java: ZoneOffset - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/ZoneOffset.html> · `java.time.ZoneOffset`
- Java: Duration - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/Duration.html> · `java.time.Duration`
- Java: ChronoUnit e truncatedTo - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/temporal/ChronoUnit.html> · `java.time.temporal`
- Java: DateTimeFormatter - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/format/DateTimeFormatter.html> · `java.time.format`
- Java: BigDecimal - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigDecimal.html> · `java.math.BigDecimal`
- Java: MathContext - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/MathContext.html> · `java.math.MathContext`
- Java: RoundingMode - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/RoundingMode.html> · `java.math.RoundingMode`
- Java: HttpClient - <https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html> · `java.net.http.HttpClient`
- Java: HttpRequest - <https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.html> · `java.net.http.HttpRequest` `java.net.http.HttpResponse`
- Java: HttpURLConnection (só constantes de status) - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/HttpURLConnection.html> · `java.net.HttpURLConnection`
- Java: URLEncoder - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/URLEncoder.html> · `java.net.URLEncoder`
- Java: URI - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/URI.html> · `java.net.URI`
- Java: MessageDigest - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/security/MessageDigest.html> · `java.security.MessageDigest`
- Java: HexFormat - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/HexFormat.html> · `java.util.HexFormat`
- Java: Base64 - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Base64.html> · `java.util.Base64`
- Java: UUID - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/UUID.html> · `java.util.UUID`
- Java: Locale - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Locale.html> · `java.util.Locale`
- Java: Collator e decomposição - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/Collator.html> · `java.text.Collator`
- Java: RuleBasedCollator - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/RuleBasedCollator.html> · `java.text.RuleBasedCollator`
- Java: Normalizer - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/Normalizer.html> · `java.text.Normalizer`
- Java: DecimalFormat (não sincronizado) - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/text/DecimalFormat.html> · `java.text.DecimalFormat` `java.text.DecimalFormatSymbols`
- Java: ConcurrentHashMap - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html> · `java.util.concurrent.ConcurrentHashMap`
- Java: CompletableFuture - <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CompletableFuture.html> · `java.util.concurrent.CompletableFuture`
- Java: thread virtual - <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Thread.html> · `texto:startVirtualThread`
- Java: Connection e prazo da rede - <https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/Connection.html> · `java.sql.Connection` `texto:networkTimeout`
- Java: Semaphore - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html> · `java.util.concurrent.Semaphore`
- Java: Files - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/file/Files.html> · `java.nio.file`
- Java: ImageIO - <https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/javax/imageio/ImageIO.html> · `javax.imageio.ImageIO`
- Java: ImageReader - <https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/javax/imageio/ImageReader.html> · `javax.imageio.ImageReader`
- Java: MemoryCacheImageInputStream - <https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/javax/imageio/stream/MemoryCacheImageInputStream.html> · `javax.imageio.stream`
- Gradle: Plugins de convenção (scripts pré-compilados) - <https://docs.gradle.org/9.1.0/userguide/implementing_gradle_plugins_precompiled.html> · `texto:kotlin-dsl` `texto:erp.kotlin` `texto:erp.spring` `texto:erp.app`
- Gradle: Composite build (includeBuild) - <https://docs.gradle.org/9.1.0/userguide/composite_builds.html> · `texto:includeBuild`
- Gradle: --continue (seguir as demais tarefas depois de uma falha) - <https://docs.gradle.org/9.1.0/userguide/command_line_interface.html#sec:continue_build_on_failure> · `texto:pitest --continue`
- Gradle: Version catalog - <https://docs.gradle.org/9.1.0/userguide/version_catalogs.html> · `arquivo:gradle/libs.versions.toml` `texto:VersionCatalogsExtension`
- Gradle: Dependency locking - <https://docs.gradle.org/9.1.0/userguide/dependency_locking.html> · `texto:dependencyLocking` `texto:lockAllConfigurations` `arquivo:*gradle.lockfile`
- Gradle: Configuração lazy - <https://docs.gradle.org/9.1.0/userguide/lazy_configuration.html> · `texto:providers.gradleProperty`
- Gradle: Registro de tarefas sem criar - <https://docs.gradle.org/9.1.0/userguide/task_configuration_avoidance.html> · `texto:tasks.register` `texto:configureEach` `texto:tasks.named`
- java-library: api x implementation - <https://docs.gradle.org/9.1.0/userguide/java_library_plugin.html>
- Gradle: Plugin application - <https://docs.gradle.org/9.1.0/userguide/application_plugin.html> · `texto:distTar` `texto:installDist`
- Gradle: Platforms / BOM - <https://docs.gradle.org/9.1.0/userguide/platforms.html>
- Gradle: JavaCompile e options.release - <https://docs.gradle.org/9.1.0/dsl/org.gradle.api.tasks.compile.JavaCompile.html> · `texto:options.release` `texto:JavaCompile`
- Gradle: Plugin JaCoCo - <https://docs.gradle.org/9.1.0/userguide/jacoco_plugin.html> · `texto:jacocoTestReport` `texto:executionData`
- Gradle: Agregação do JaCoCo - <https://docs.gradle.org/9.1.0/userguide/jacoco_report_aggregation_plugin.html> · `texto:rootProject.subprojects`
- Gradle: Configuration cache: exigências - <https://docs.gradle.org/9.1.0/userguide/configuration_cache_requirements.html> · `texto:doLast`
- Gradle: Repositórios centralizados - <https://docs.gradle.org/9.1.0/userguide/centralizing_repositories.html> · `texto:mavenCentral`
- Gradle: Init scripts - <https://docs.gradle.org/9.1.0/userguide/init_scripts.html> · `arquivo:.github/gradle/central.gradle`
- Gradle: Wrapper e checksum - <https://docs.gradle.org/9.1.0/userguide/gradle_wrapper.html> · `arquivo:gradle/wrapper/*`
- Compatibilidade Gradle x Java - <https://docs.gradle.org/9.1.0/userguide/compatibility.html> · `arquivo:gradle/wrapper/*`
- JaCoCo 0.8.14 e Java 25 - <https://www.jacoco.org/jacoco/trunk/doc/changes.html> · `texto:jacoco.toolVersion`
- ktlint-gradle - <https://github.com/JLLeitschuh/ktlint-gradle> · `texto:org.jlleitschuh.gradle.ktlint` `texto:ktlintCheck`
- ktlint 1.7.1: regras padrão - <https://github.com/ktlint/ktlint/blob/1.7.1/documentation/release-latest/docs/rules/standard.md> · `arquivo:.editorconfig`
- detekt: tarefas do Gradle - <https://detekt.dev/docs/gettingstarted/gradle/> · `texto:dev.detekt` `texto:dev.detekt.gradle.Detekt`
- detekt: resolução de tipos - <https://detekt.dev/docs/gettingstarted/type-resolution/> · `texto:detektMain`
- detekt: regras de complexidade - <https://detekt.dev/docs/rules/complexity/> · `arquivo:detekt*.yml`
- detekt: regras de estilo - <https://detekt.dev/docs/rules/style/> · `texto:UnusedImport` `texto:MagicNumber`
- detekt: regras de desempenho (SpreadOperator) - <https://detekt.dev/docs/rules/performance/> · `texto:SpreadOperator`
- detekt: configuração - <https://detekt.dev/docs/introduction/configurations/> · `arquivo:detekt*.yml`
- gradle-pitest-plugin - <https://gradle-pitest-plugin.solidsoft.info/> · `texto:info.solidsoft.pitest`
- Pitest: filtros e plugins - <https://pitest.org/quickstart/advanced/> · `org.pitest` `arquivo:tools/mutation-filter/*`
- pitest-junit5-plugin - <https://github.com/pitest/pitest-junit5-plugin> · `texto:junit5PluginVersion`
- Python: subprocess - <https://docs.python.org/3/library/subprocess.html> · `texto:subprocess.`
- Python: http.client: exceções - <https://docs.python.org/3/library/http.client.html> · `texto:http.client` `texto:HTTPException`
- Python: urllib.request - <https://docs.python.org/3/library/urllib.request.html> · `texto:urllib.request` `texto:urllib.error`
- Python: urllib.parse - <https://docs.python.org/3/library/urllib.parse.html> · `texto:urllib.parse`
- Python: ssl - <https://docs.python.org/3/library/ssl.html> · `texto:ssl.create_default_context`
- Python: tarfile e filtros de extração - <https://docs.python.org/3/library/tarfile.html> · `texto:tarfile` `texto:extractall`
- Python: zipfile - <https://docs.python.org/3/library/zipfile.html> · `texto:zipfile`
- Python: gzip - <https://docs.python.org/3/library/gzip.html> · `texto:import gzip` `texto:gzip.open`
- Python: hashlib - <https://docs.python.org/3/library/hashlib.html> · `texto:hashlib`
- Python: hmac - <https://docs.python.org/3/library/hmac.html> · `texto:hmac.`
- Python: secrets - <https://docs.python.org/3/library/secrets.html> · `texto:import secrets`
- Python: tempfile - <https://docs.python.org/3/library/tempfile.html> · `texto:tempfile.`
- Python: fcntl - <https://docs.python.org/3/library/fcntl.html> · `texto:fcntl`
- Python: concurrent.futures - <https://docs.python.org/3/library/concurrent.futures.html> · `texto:concurrent.futures` `texto:ThreadPoolExecutor`
- Python: xml.etree.ElementTree - <https://docs.python.org/3/library/xml.etree.elementtree.html> · `texto:xml.etree`
- Python: argparse - <https://docs.python.org/3/library/argparse.html> · `texto:argparse.`
- PyMySQL: conexão - <https://pymysql.readthedocs.io/en/latest/modules/connections.html> · `pymysql`
- PyMySQL: cursores - <https://pymysql.readthedocs.io/en/latest/modules/cursors.html> · `pymysql.cursors`
- pypdf 7.2.0: extrair texto - <https://pypdf.readthedocs.io/en/7.2.0/user/extract-text.html> · `pypdf`
- pip com hashes - <https://pip.pypa.io/en/stable/topics/secure-installs/> · `texto:--require-hashes` `arquivo:*review-requirements.txt`
- Ruff: configuração - <https://docs.astral.sh/ruff/configuration/> · `arquivo:ruff.toml`
- Claude: Messages API - <https://platform.claude.com/docs/en/api/messages/create> · `anthropic` `texto:messages.create`
- Claude: stop reasons - <https://platform.claude.com/docs/en/build-with-claude/handling-stop-reasons> · `texto:stop_reason`
- Claude: effort - <https://platform.claude.com/docs/en/build-with-claude/effort> · `texto:output_config`
- Claude: pensamento e max_tokens - <https://platform.claude.com/docs/en/build-with-claude/thinking/reference/configuration> · `texto:max_tokens`
- Claude: fallback no servidor - <https://platform.claude.com/docs/en/build-with-claude/refusals-and-fallback/server-side-fallback> · `texto:betas` `texto:fallbacks`
- Claude: modelo Opus 5.5 - <https://platform.claude.com/docs/en/models/opus-5-5/overview> · `texto:claude-opus-5-5`
- OSV: querybatch - <https://google.github.io/osv.dev/post-v1-querybatch/> · `texto:api.osv.dev`
- OSV: vulns - <https://google.github.io/osv.dev/get-v1-vulns/> · `texto:api.osv.dev/v1/vulns`
- deps.dev v3 - <https://docs.deps.dev/api/v3/> · `texto:api.deps.dev`
- GitHub REST: quebras da 2026-03-10 - <https://docs.github.com/en/rest/about-the-rest-api/breaking-changes?apiVersion=2026-03-10> · `texto:merge_commit_sha`
- java.sql: Connection, PreparedStatement e ResultSet - <https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/java/sql/package-summary.html> · `java.sql`
- Java: DataSource - <https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/javax/sql/DataSource.html> · `javax.sql`
- Java: BigInteger - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigInteger.html> · `java.math.BigInteger`
- Java: LocalTime - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/time/LocalTime.html> · `java.time.LocalTime`
- Java: Optional - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Optional.html> · `java.util.Optional`
- Java: Properties - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Properties.html> · `java.util.Properties`
- java.io - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/io/package-summary.html> · `java.io`
- Java: Reflexão do Java e Proxy - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/package-summary.html> · `java.lang.reflect`
- java.util.concurrent: executores, travas e barreiras - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html> · `java.util.concurrent`
- Java: InetSocketAddress - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/InetSocketAddress.html> · `java.net.InetSocketAddress`
- Java: Principal - <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/security/Principal.html> · `java.security.Principal`
- Java: BufferedImage - <https://docs.oracle.com/en/java/javase/25/docs/api/java.desktop/java/awt/image/BufferedImage.html> · `java.awt.image`
- HttpServer do JDK (testes) - <https://docs.oracle.com/en/java/javase/25/docs/api/jdk.httpserver/com/sun/net/httpserver/HttpServer.html> · `com.sun.net.httpserver`
- kotlin.random - <https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.random/-random/> · `kotlin.random`
- SLF4J - <https://www.slf4j.org/manual.html> · `org.slf4j`

## Spring no servidor

- Spring MVC: controllers anotados (@RestController) - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann.html> · `org.springframework.web.bind.annotation.RestController`
- Spring MVC: mapeamento de rotas - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-requestmapping.html> · `org.springframework.web.bind.annotation.RequestMapping` `org.springframework.web.bind.annotation.GetMapping` `org.springframework.web.bind.annotation.PutMapping` `org.springframework.web.bind.annotation.PostMapping` `org.springframework.web.bind.annotation.PatchMapping` `org.springframework.web.bind.annotation.DeleteMapping` `org.springframework.web.bind.annotation.PathVariable`
- Spring MVC: @RequestParam - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/requestparam.html> · `org.springframework.web.bind.annotation.RequestParam`
- Spring MVC: conversão de datas nos parâmetros - <https://docs.spring.io/spring-boot/4.0/reference/web/servlet.html> · `org.springframework.web.bind.annotation.RequestParam`
- Spring MVC: @RequestBody - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/requestbody.html> · `org.springframework.web.bind.annotation.RequestBody`
- Spring MVC: objeto de consulta por construtor (@ModelAttribute implícito) - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/modelattrib-method-args.html>
- Spring MVC: ResponseEntity - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-methods/responseentity.html> · `org.springframework.http.ResponseEntity`
- Spring MVC: @ResponseStatus - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/web/bind/annotation/ResponseStatus.html> · `org.springframework.web.bind.annotation.ResponseStatus`
- Spring MVC: @RestControllerAdvice - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-advice.html> · `org.springframework.web.bind.annotation.RestControllerAdvice`
- Spring MVC: @ExceptionHandler - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-controller/ann-exceptionhandler.html> · `org.springframework.web.bind.annotation.ExceptionHandler` `org.springframework.web.method.annotation.ExceptionHandlerMethodResolver` `org.springframework.http.converter.HttpMessageNotReadableException` `org.springframework.web.method.annotation.MethodArgumentTypeMismatchException`
- Spring MVC: corpo de erro e ProblemDetail (RFC 9457) - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-ann-rest-exceptions.html>
- Spring MVC: HandlerInterceptor - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-servlet/handlermapping-interceptor.html> · `org.springframework.web.servlet.HandlerInterceptor` `org.springframework.web.method.HandlerMethod`
- Spring MVC: registro de interceptors (WebMvcConfigurer) - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-config/interceptors.html> · `org.springframework.web.servlet.config.annotation.WebMvcConfigurer` `org.springframework.web.servlet.config.annotation.InterceptorRegistry`
- Spring MVC: HandlerMethodArgumentResolver - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/web/method/support/HandlerMethodArgumentResolver.html> · `org.springframework.web.method.support.HandlerMethodArgumentResolver`
- Spring MVC: requisição assíncrona (DeferredResult) - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-ann-async.html> · `org.springframework.web.context.request.async.DeferredResult`
- Spring MVC: RequestContextHolder - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/web/context/request/RequestContextHolder.html> · `org.springframework.web.context.request.RequestContextHolder` `org.springframework.web.context.request.ServletRequestAttributes`
- Spring MVC: conversores de mensagem JSON - <https://docs.spring.io/spring-framework/reference/7.0/web/webmvc/mvc-config/message-converters.html> · `org.springframework.http.converter`
- Security: SecurityFilterChain - <https://docs.spring.io/spring-security/reference/7.0/servlet/architecture.html> · `org.springframework.security.web.SecurityFilterChain` `org.springframework.security.config.annotation.web.builders.HttpSecurity`
- Security: authorizeHttpRequests - <https://docs.spring.io/spring-security/reference/7.0/servlet/authorization/authorize-http-requests.html> · `texto:authorizeHttpRequests`
- Security: comparar o caminho do pedido (PathPatternRequestMatcher) - <https://docs.spring.io/spring-security/reference/7.0/api/java/org/springframework/security/web/servlet/util/matcher/PathPatternRequestMatcher.html> · `org.springframework.security.web.servlet.util.matcher`
- Security: resource server JWT (NimbusJwtDecoder, emissor e audiência) - <https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/jwt.html> · `org.springframework.security.oauth2.jwt` `org.springframework.security.oauth2.jwt.NimbusJwtDecoder` `org.springframework.security.oauth2.jwt.JwtValidators` `org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator`
- Security: vários emissores (JwtIssuerAuthenticationManagerResolver) - <https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/multitenancy.html> · `org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver` `org.springframework.security.authentication.AuthenticationManagerResolver` `org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider`
- Security: JwtClaimValidator - <https://docs.spring.io/spring-security/reference/7.0/api/java/org/springframework/security/oauth2/jwt/JwtClaimValidator.html> · `org.springframework.security.oauth2.jwt.JwtClaimValidator` `org.springframework.security.oauth2.jwt.JwtClaimNames`
- Security: resposta 401 e token Bearer (AuthenticationEntryPoint) - <https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/bearer-tokens.html> · `texto:authenticationEntryPoint` `texto:WWW_AUTHENTICATE` `org.springframework.security.oauth2.server.resource.InvalidBearerTokenException`
- Security: metadados do recurso protegido (novo no 7.0) - <https://docs.spring.io/spring-security/reference/7.0/servlet/oauth2/resource-server/protected-resource-metadata.html> · `texto:oauth2ResourceServer`
- Security: sessão sem estado - <https://docs.spring.io/spring-security/reference/7.0/servlet/authentication/session-management.html> · `texto:SessionCreationPolicy.STATELESS` `texto:sessionManagement`
- Security: CSRF - <https://docs.spring.io/spring-security/reference/7.0/servlet/exploits/csrf.html>
- Security: cabeçalhos de resposta - <https://docs.spring.io/spring-security/reference/7.0/servlet/exploits/headers.html> · `texto:.headers {` `texto:contentSecurityPolicy`
- Security: SecurityContextHolder e Authentication - <https://docs.spring.io/spring-security/reference/7.0/servlet/authentication/architecture.html> · `org.springframework.security.core.context.SecurityContextHolder` `org.springframework.security.core.Authentication`
- Transação declarativa (@Transactional), proxy e autoinvocação - <https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/annotations.html> · `org.springframework.transaction.annotation.Transactional`
- Transação: propagação - <https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/declarative/tx-propagation.html> · `texto:Propagation.MANDATORY` `texto:Propagation.REQUIRES_NEW`
- Transação: isolamento - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/annotation/Isolation.html> · `org.springframework.transaction.annotation.Isolation`
- Transação programática (TransactionTemplate) - <https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/programmatic.html> · `org.springframework.transaction.support.TransactionTemplate` `org.springframework.transaction.PlatformTransactionManager` `org.springframework.transaction.TransactionDefinition`
- Transação: suspender e retomar (AbstractPlatformTransactionManager) - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/support/AbstractPlatformTransactionManager.html> · `org.springframework.jdbc.support.JdbcTransactionManager` `texto:doSuspend`
- JDBC: destino da conexão por chave (AbstractRoutingDataSource) - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/datasource/lookup/AbstractRoutingDataSource.html> · `org.springframework.jdbc.datasource.lookup`
- Eventos: ApplicationEventPublisher - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/context/ApplicationEventPublisher.html> · `org.springframework.context.ApplicationEventPublisher`
- Eventos: @TransactionalEventListener e fase - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/transaction/event/TransactionalEventListener.html> · `org.springframework.transaction.event.TransactionalEventListener` `org.springframework.transaction.event.TransactionPhase`
- JDBC: JdbcTemplate e JdbcOperations - <https://docs.spring.io/spring-framework/reference/7.0/data-access/jdbc/core.html> · `org.springframework.jdbc.core.JdbcTemplate` `org.springframework.jdbc.core.JdbcOperations`
- JDBC: NamedParameterJdbcTemplate e listas no IN - <https://docs.spring.io/spring-framework/reference/7.0/data-access/jdbc/parameter-handling.html> · `org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate`
- JDBC: batchUpdate - <https://docs.spring.io/spring-framework/reference/7.0/data-access/jdbc/advanced.html> · `texto:batchUpdate`
- JDBC: RowMapper - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/core/RowMapper.html> · `org.springframework.jdbc.core.RowMapper`
- JDBC: tradução pelo código do banco (SQLErrorCodeSQLExceptionTranslator) - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/jdbc/support/SQLErrorCodeSQLExceptionTranslator.html> · `org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator` `org.springframework.jdbc.support.SQLExceptionTranslator`
- DAO: tradução de exceções (@Repository) - <https://docs.spring.io/spring-framework/reference/7.0/data-access/dao.html> · `org.springframework.stereotype.Repository` `org.springframework.dao.DataIntegrityViolationException`
- DAO: PessimisticLockingFailureException - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/dao/PessimisticLockingFailureException.html> · `org.springframework.dao.PessimisticLockingFailureException` `org.springframework.dao.CannotAcquireLockException`
- DAO: DuplicateKeyException - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/dao/DuplicateKeyException.html> · `org.springframework.dao.DuplicateKeyException`
- Container: estereótipos e varredura - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/classpath-scanning.html> · `org.springframework.stereotype.Service` `org.springframework.stereotype.Component`
- Container: @Configuration e @Bean - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/java/bean-annotation.html> · `org.springframework.context.annotation.Bean` `org.springframework.context.annotation.Configuration`
- Container: @Value - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/annotation-config/value-annotations.html> · `org.springframework.beans.factory.annotation.Value` `texto:@param:Value`
- Container: BeanFactoryPostProcessor - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/factory-extension.html> · `org.springframework.beans.factory.config.BeanFactoryPostProcessor`
- Kotlin: classes abertas para o proxy (plugin spring) - <https://docs.spring.io/spring-framework/reference/7.0/languages/kotlin/spring-projects-in.html>
- Boot: @SpringBootApplication e runApplication - <https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/autoconfigure/SpringBootApplication.html> · `org.springframework.boot.autoconfigure.SpringBootApplication` `org.springframework.boot.runApplication`
- Boot: ApplicationRunner - <https://docs.spring.io/spring-boot/4.0/reference/features/spring-application.html> · `org.springframework.boot.ApplicationRunner` `org.springframework.boot.ApplicationArguments` `org.springframework.boot.DefaultApplicationArguments`
- Boot: configuração externa - <https://docs.spring.io/spring-boot/4.0/reference/features/external-config.html> · `arquivo:*application.properties`
- Boot: propriedades da versão 4.0 - <https://docs.spring.io/spring-boot/4.0/appendix/application-properties/index.html> · `arquivo:*application.properties`
- Boot: @ConditionalOnBooleanProperty - <https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/autoconfigure/condition/ConditionalOnBooleanProperty.html> · `org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty`
- Boot: Flyway na partida e conexão própria - <https://docs.spring.io/spring-boot/4.0/how-to/data-initialization.html> · `texto:spring.flyway.` `org.flywaydb.core`
- Boot: FlywayMigrationStrategy - <https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/flyway/autoconfigure/FlywayMigrationStrategy.html> · `org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy`
- Boot: DataSource - <https://docs.spring.io/spring-boot/4.0/reference/data/sql.html> · `texto:spring.datasource.`
- Boot: DataSource própria com DataSourceProperties - <https://docs.spring.io/spring-boot/4.0/how-to/data-access.html> · `org.springframework.boot.jdbc.autoconfigure.DataSourceProperties`
- Boot: proxy à frente e opções do Tomcat - <https://docs.spring.io/spring-boot/4.0/how-to/webserver.html> · `texto:server.forward-headers-strategy` `texto:server.tomcat.max-swallow-size`
- Boot: encerramento gradual - <https://docs.spring.io/spring-boot/4.0/reference/web/graceful-shutdown.html> · `texto:server.shutdown`
- Boot: JSON e JsonMapperBuilderCustomizer - <https://docs.spring.io/spring-boot/4.0/how-to/spring-mvc.html> · `org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer`
- HikariCP: tamanho do pool, isolamento e SQL inicial - <https://github.com/brettwooldridge/HikariCP#gear-configuration-knobs-baby> · `texto:spring.datasource.hikari.`
- HikariCP: quantas conexões, e a thread que segura mais de uma - <https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing> · `com.zaxxer.hikari`
- Jackson 3: JsonMapper - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/json/JsonMapper.html> · `tools.jackson.databind.ObjectMapper` `tools.jackson.databind.json` `tools.jackson.databind.SerializationFeature`
- Jackson 3: JsonNode - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/JsonNode.html> · `tools.jackson.databind.JsonNode` `tools.jackson.databind.node`
- Jackson 3: SimpleModule e serializadores - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/module/SimpleModule.html> · `tools.jackson.databind.module` `tools.jackson.databind.ser` `tools.jackson.databind.ValueSerializer` `tools.jackson.databind.SerializationContext` `tools.jackson.core.JsonGenerator`
- Jackson 3: ValueDeserializer - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/ValueDeserializer.html> · `tools.jackson.databind.ValueDeserializer` `tools.jackson.databind.DeserializationContext` `tools.jackson.core.JsonParser` `tools.jackson.core.type`
- Jackson 3: DeserializationFeature - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/DeserializationFeature.html> · `tools.jackson.databind.DeserializationFeature`
- Jackson 3: EnumFeature - <https://www.javadoc.io/static/tools.jackson.core/jackson-databind/3.1.0/tools.jackson.databind/tools/jackson/databind/cfg/EnumFeature.html> · `tools.jackson.databind.cfg.EnumFeature`
- Jackson 3: limites de leitura (StreamReadConstraints) - <https://github.com/FasterXML/jackson-core/blob/jackson-core-3.1.9/src/main/java/tools/jackson/core/StreamReadConstraints.java> · `tools.jackson.core.StreamReadConstraints` `tools.jackson.core.exc` `tools.jackson.core.json`
- Jackson: anotações - <https://github.com/FasterXML/jackson-annotations/wiki/Jackson-Annotations> · `com.fasterxml.jackson.annotation`
- Jackson: mix-ins - <https://github.com/FasterXML/jackson-docs/wiki/JacksonMixInAnnotations> · `texto:setMixInAnnotation`
- Jackson: módulo Kotlin (readValue) - <https://github.com/FasterXML/jackson-module-kotlin> · `tools.jackson.module.kotlin`
- Spring Boot: janela de suporte da linha 4.0 - <https://spring.io/projects/spring-boot>
- Servlet: HttpServletRequest e HttpServletResponse - <https://jakarta.ee/specifications/servlet/6.1/apidocs/jakarta.servlet/jakarta/servlet/http/package-summary> · `jakarta.servlet`
- AOP: advisors e interceptadores - <https://docs.spring.io/spring-framework/reference/7.0/core/aop-api.html> · `org.springframework.aop` `org.aopalliance`
- ASM do Spring (leitura de bytecode) - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/asm/package-summary.html> · `org.springframework.asm`
- Ambiente e perfis - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/environment.html> · `org.springframework.core.env` `org.springframework.context.annotation.Profile`
- Jackson 3: exceções - <https://javadoc.io/doc/tools.jackson.core/jackson-core/latest/tools.jackson.core/tools/jackson/core/JacksonException.html> · `tools.jackson.core.JacksonException`
- Recursos do classpath - <https://docs.spring.io/spring-framework/reference/7.0/core/resources.html> · `org.springframework.core.io`
- Spring Framework: javadoc - <https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/index.html> · `org.springframework`

## Banco, identidade, borda e entrega

- MariaDB: níveis de isolamento (READ COMMITTED e REPEATABLE READ) - <https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-transaction> · `texto:transaction-isolation` `texto:Isolation.`
- MariaDB: innodb_snapshot_isolation e erro 1020 - <https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1000-to-1099/e1020> · `texto:Isolation.REPEATABLE_READ`
- MariaDB: SELECT ... FOR UPDATE - <https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update> · `texto:for update`
- MariaDB: LOCK IN SHARE MODE - <https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/lock-in-share-mode> · `texto:lock in share mode`
- MariaDB: WAIT e NOWAIT - <https://mariadb.com/docs/server/reference/sql-statements/transactions/wait-and-nowait> · `texto:for update nowait`
- MariaDB: deadlock (erro 1213) - <https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1200-to-1299/e1213> · `texto:for update`
- MariaDB: espera de trava (innodb_lock_wait_timeout) - <https://mariadb.com/docs/server/server-usage/storage-engines/innodb/innodb-system-variables> · `texto:connection-init-sql`
- MariaDB: espera de trava esgotada (erro 1205) - <https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1200-to-1299/e1205> · `texto:innodb_lock_wait_timeout`
- MariaDB: max_statement_time e erro 1969 - <https://mariadb.com/docs/server/reference/error-codes/mariadb-error-codes-1900-to-1999/e1969> · `texto:max_statement_time`
- MariaDB: SET STATEMENT ... FOR - <https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/set-commands/set-statement> · `texto:set statement`
- MariaDB: INSERT ... ON DUPLICATE KEY UPDATE e VALUES() - <https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update> · `texto:on duplicate key update`
- MariaDB: INSERT IGNORE - <https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-ignore> · `texto:insert ignore`
- MariaDB: comparação de linhas (row constructor) e índice - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/row-constructor-optimization> · `texto:)<(?` `texto:)>(?`
- MariaDB: índice único longo (USING HASH) - <https://mariadb.com/docs/server/reference/sql-statements/data-definition/create/create-table> · `texto:using hash` `texto:longtext`
- MariaDB: tamanho máximo da chave do índice no InnoDB - <https://mariadb.com/docs/server/server-usage/storage-engines/innodb/innodb-limitations> · `texto:unique key`
- MariaDB: mudar coluna e índice (ALTER TABLE) - <https://mariadb.com/docs/server/reference/sql-statements/data-definition/alter/alter-table> · `texto:modify column` `texto:drop index` `texto:rename column`
- MariaDB: sessões abertas (information_schema.processlist) - <https://mariadb.com/docs/server/reference/system-tables/information-schema/information-schema-tables/information-schema-processlist-table> · `texto:processlist`
- MariaDB: CTE recursiva - <https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/common-table-expressions/recursive-common-table-expressions-overview> · `texto:with recursive`
- MariaDB: função de janela ROW_NUMBER - <https://mariadb.com/docs/server/reference/sql-functions/special-functions/window-functions/row_number> · `texto:row_number()`
- MariaDB: SUM como função de janela - <https://mariadb.com/docs/server/reference/sql-functions/aggregate-functions/sum> · `texto:sum(quantity) over`
- MariaDB: JSON_TABLE e NESTED PATH - <https://mariadb.com/docs/server/reference/sql-functions/special-functions/json-functions/json_table> · `texto:json_table`
- MariaDB: funções JSON - <https://mariadb.com/docs/server/reference/sql-functions/special-functions/json-functions> · `texto:json_value` `texto:json_extract` `texto:json_contains` `texto:json_object` `texto:json_valid`
- MariaDB: JSON_ARRAYAGG e limite do resultado - <https://mariadb.com/docs/server/reference/sql-functions/aggregate-functions/json_arrayagg> · `texto:json_arrayagg`
- MariaDB: GROUP_CONCAT - <https://mariadb.com/docs/server/reference/sql-functions/aggregate-functions/group_concat> · `texto:group_concat`
- MariaDB: colunas geradas STORED - <https://mariadb.com/docs/server/reference/sql-statements/data-definition/create/generated-columns> · `texto:generated always`
- MariaDB: CHECK - <https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint> · `texto:check (`
- MariaDB: chaves estrangeiras - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/optimization-and-indexes/foreign-keys> · `texto:foreign key` `texto:foreign_key_checks`
- MariaDB: gatilhos (CREATE TRIGGER) - <https://mariadb.com/docs/server/server-usage/triggers-events/triggers/create-trigger> · `texto:create trigger` `texto:create or replace trigger`
- MariaDB: DROP TRIGGER - <https://mariadb.com/docs/server/reference/sql-statements/data-definition/drop/drop-trigger> · `texto:drop trigger`
- MariaDB: SIGNAL - <https://mariadb.com/docs/server/reference/sql-statements/programmatic-compound-statements/signal> · `texto:signal sqlstate`
- MariaDB: bloco BEGIN NOT ATOMIC fora de rotina - <https://mariadb.com/docs/server/reference/sql-statements/programmatic-compound-statements/begin-end> · `texto:begin not atomic`
- MariaDB: EXPLAIN - <https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain> · `texto:"explain `
- MariaDB: EXPLAIN FORMAT=JSON - <https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/explain-format-json> · `texto:explain format=json`
- MariaDB: rastro do otimizador (optimizer_trace) - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizer/optimizer-trace/optimizer-trace-overview> · `texto:optimizer_trace`
- MariaDB: otimizações ligadas (optimizer_switch) - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/optimizer-switch> · `texto:optimizer_switch`
- MariaDB: salto por grupo no índice (MIN/MAX com GROUP BY) - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizer/minmax-optimization> · `texto:group by plant_id,partner`
- MariaDB: FORCE INDEX - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/query-optimizations/force-index> · `texto:force index`
- MariaDB: visões - <https://mariadb.com/docs/server/server-usage/views/create-view> · `texto:create view` `texto:create or replace view`
- MariaDB: DECIMAL - <https://mariadb.com/docs/server/reference/data-types/numeric-data-types/decimal> · `texto:decimal(18,2)` `texto:decimal(18,6)`
- MariaDB: DATETIME(6) - <https://mariadb.com/docs/server/reference/data-types/date-and-time-data-types/datetime> · `texto:datetime(6)`
- MariaDB: UTC_TIMESTAMP - <https://mariadb.com/docs/server/reference/sql-functions/date-time-functions/utc_timestamp> · `texto:utc_timestamp(6)`
- MariaDB: tipo UUID - <https://mariadb.com/docs/server/reference/data-types/string-data-types/uuid-data-type>
- MariaDB: collation NO PAD - <https://mariadb.com/docs/server/reference/data-types/string-data-types/char> · `texto:utf8mb4_nopad_bin`
- MariaDB: contadores da sessão (SHOW STATUS) - <https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/show/show-status> · `texto:show session status`
- MariaDB: linhas lidas (Handler_read_*) - <https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/system-variables/server-status-variables> · `texto:handler_read_`
- MariaDB: estatísticas da tabela (ANALYZE TABLE) - <https://mariadb.com/docs/server/reference/sql-statements/table-statements/analyze-table> · `texto:analyze table`
- MariaDB: tabela de sequência (seq_1_to_N) - <https://mariadb.com/docs/server/server-usage/storage-engines/sequence-storage-engine> · `texto:seq_1_to_`
- MariaDB: DDL faz commit implícito - <https://mariadb.com/docs/server/reference/sql-statements/transactions/sql-statements-that-cause-an-implicit-commit> · `arquivo:*db/migration/*.sql` `texto:alter table` `texto:create table`
- MariaDB em contêiner: healthcheck.sh - <https://mariadb.com/docs/server/server-management/automated-mariadb-deployment-and-administration/docker-and-mariadb/using-healthcheck-sh> · `texto:healthcheck.sh`
- Connector/J: URL e parâmetros (connectTimeout, socketTimeout) - <https://mariadb.com/docs/connectors/mariadb-connector-j/about-mariadb-connector-j/connection-parameters> · `texto:jdbc:mariadb:`
- Connector/J: lote (useBulkStmtsForInserts) - <https://mariadb.com/docs/connectors/mariadb-connector-j/about-mariadb-connector-j/connection-parameters> · `texto:batchUpdate`
- Flyway: suporte ao MariaDB (flyway-mysql) - <https://documentation.red-gate.com/flyway/reference/database-driver-reference/mariadb> · `texto:org.flywaydb:flyway-mysql`
- Flyway: falha de migração sem transação de DDL - <https://documentation.red-gate.com/flyway/reference/usage/frequently-asked-questions>
- Flyway: repair - <https://documentation.red-gate.com/flyway/reference/commands/repair> · `texto:flyway_history_`
- Flyway: ignoreMigrationPatterns (*:future) - <https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-ignore-migration-patterns-setting> · `texto:ignoreMigrationPatterns` `arquivo:*Readiness.kt`
- Flyway: validate - <https://documentation.red-gate.com/flyway/reference/commands/validate> · `texto:validateOnMigrate`
- Flyway: baselineOnMigrate - <https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-baseline-on-migrate-setting> · `texto:baselineOnMigrate` `texto:baselineVersion`
- Flyway: tabela de histórico por instância - <https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-table-setting> · `texto:.table(history)`
- Flyway: locations - <https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-locations-setting> · `texto:.locations(`
- Flyway: callbacks SQL (beforeEachMigrate) - <https://documentation.red-gate.com/flyway/reference/callback-events> · `arquivo:*beforeEachMigrate.sql`
- Keycloak: correções de segurança e versão - <https://github.com/keycloak/keycloak/security/advisories/GHSA-6qm4-x97f-55fh> · `texto:keycloak/keycloak:`
- Keycloak: "esqueci a senha" e SMTP do realm - <https://www.keycloak.org/docs/latest/server_admin/index.html> · `texto:resetPasswordAllowed` `texto:smtpServer`
- Keycloak: redirect URIs do cliente - <https://www.keycloak.org/docs/latest/server_admin/index.html#unspecific-redirect-uris_server_administration_guide> · `texto:redirectUris`
- Keycloak: cliente público com PKCE S256 - <https://www.keycloak.org/securing-apps/javascript-adapter> · `texto:pkce.code.challenge.method` `texto:publicClient`
- Keycloak: proteção contra força bruta - <https://www.keycloak.org/docs/latest/server_admin/index.html#password-guess-brute-force-attacks> · `texto:bruteForceProtected` `texto:failureFactor`
- Keycloak: perfil de usuário declarativo - <https://www.keycloak.org/docs/latest/server_admin/index.html#user-profile> · `texto:users/profile`
- Keycloak: conta de serviço (client credentials) - <https://www.keycloak.org/docs/latest/server_admin/index.html#_service_accounts> · `texto:serviceAccountsEnabled` `texto:client_credentials`
- Keycloak: Admin REST API de usuários - <https://www.keycloak.org/docs-api/latest/rest-api/index.html> · `arquivo:*KeycloakDirectory.kt` `texto:/admin/realms/`
- Keycloak: tema de login - <https://www.keycloak.org/ui-customization/themes> · `arquivo:infra/themes/*`
- Keycloak: guia de atualização e escopo da Admin API - <https://www.keycloak.org/docs/latest/upgrading/index.html> · `texto:kc-admin-api` `texto:serverinfo` `texto:keycloak/keycloak:`
- Keycloak: start-dev e start - <https://www.keycloak.org/server/configuration> · `texto:start-dev`
- Keycloak: importação de realm na partida - <https://www.keycloak.org/server/containers> · `texto:--import-realm`
- Keycloak: hostname e caminho relativo - <https://www.keycloak.org/server/hostname> · `texto:KC_HOSTNAME` `texto:KC_HTTP_RELATIVE_PATH`
- nginx: add_header e herança - <https://nginx.org/en/docs/http/ngx_http_headers_module.html> · `texto:add_header`
- nginx: proxy_pass e proxy_set_header - <https://nginx.org/en/docs/http/ngx_http_proxy_module.html> · `texto:proxy_pass` `texto:proxy_set_header`
- nginx: map - <https://nginx.org/en/docs/http/ngx_http_map_module.html> · `texto:map $`
- nginx: try_files - <https://nginx.org/en/docs/http/ngx_http_core_module.html#try_files> · `texto:try_files`
- nginx: client_max_body_size e server_tokens - <https://nginx.org/en/docs/http/ngx_http_core_module.html> · `texto:client_max_body_size` `texto:server_tokens`
- nginx: gzip - <https://nginx.org/en/docs/http/ngx_http_gzip_module.html> · `texto:gzip_types` `texto:gzip_min_length`
- nginx: versões mantidas - <https://nginx.org/en/download.html> · `texto:image: nginx`
- Compose: merge, !override e !reset - <https://docs.docker.com/reference/compose-file/merge/> · `texto:!override` `texto:!reset`
- Compose: healthcheck, tmpfs e portas - <https://docs.docker.com/reference/compose-file/services/> · `texto:healthcheck:` `texto:tmpfs:` `texto:host_ip`
- Compose: ordem de partida (service_healthy) - <https://docs.docker.com/compose/how-tos/startup-order/> · `texto:depends_on:` `texto:service_healthy`
- Compose: profiles - <https://docs.docker.com/compose/how-tos/profiles/> · `texto:profiles:`
- Compose: extends - <https://docs.docker.com/compose/how-tos/multiple-compose-files/extends/> · `texto:extends:`
- Actions: permissões do GITHUB_TOKEN - <https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax> · `texto:permissions:`
- Actions: gatilhos - <https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows> · `texto:pull_request:` `texto:schedule:` `texto:workflow_dispatch`
- Actions: concurrency e queue: max - <https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/control-workflow-concurrency> · `texto:concurrency:`
- Actions: âncoras YAML - <https://docs.github.com/en/actions/reference/workflows-and-actions/reusing-workflow-configurations> · `texto:- &` `texto:- *`
- Actions: ações presas por SHA - <https://docs.github.com/en/actions/reference/security/secure-use> · `texto:uses:`
- Actions: runtime Node das ações - <https://github.blog/changelog/2025-09-19-deprecation-of-node-20-on-github-actions-runners/> · `texto:uses: actions/`
- Actions: artefatos - <https://docs.github.com/en/actions/tutorials/store-and-share-data> · `texto:upload-artifact` `texto:download-artifact`
- Actions: cache de dependências - <https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching> · `texto:cache: `
- Actions: ambiente com aprovação - <https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments> · `texto:environment: `
- Actions: saídas entre jobs - <https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/pass-job-outputs> · `texto:outputs:` `texto:GITHUB_OUTPUT`
- Actions: reexecução de jobs - <https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs> · `texto:github.run_attempt`
- Actions: OIDC (id-token) - <https://docs.github.com/en/actions/reference/security/oidc> · `texto:id-token:`
- Actions: comandos de workflow (anotação de aviso) - <https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-commands> · `texto:::warning`
- Sonar: ação de análise - <https://github.com/SonarSource/sonarqube-scan-action> · `texto:SonarSource/sonarqube-scan-action`
- Sonar: ação de autenticação por OIDC - <https://github.com/SonarSource/sonarqube-auth-action> · `texto:SonarSource/sonarqube-auth-action`
- GitHub REST: artefatos e digest - <https://docs.github.com/en/rest/actions/artifacts> · `texto:artifacts/{}/zip`
- GitHub REST: versão da API - <https://docs.github.com/en/rest/about-the-rest-api/api-versions> · `texto:X-GitHub-Api-Version`
- GitHub GraphQL: PR que introduziu o commit - <https://docs.github.com/en/graphql/reference/commits> · `texto:associatedPullRequests`
- GitHub CLI: gh api com páginas - <https://cli.github.com/manual/gh_api> · `texto:--slurp` `texto:--paginate`
- GitHub CLI: comentar no PR - <https://cli.github.com/manual/gh_pr_comment> · `texto:gh pr comment`
- download-artifact: baixar pelo ID - <https://github.com/actions/download-artifact/blob/v8/README.md> · `texto:artifact-ids`
- Apache: mod_rewrite - <https://httpd.apache.org/docs/2.4/mod/mod_rewrite.html> · `arquivo:infra/staging/htaccess`
- systemd: serviço oneshot - <https://www.freedesktop.org/software/systemd/man/latest/systemd.service.html> · `texto:Type=oneshot`
- systemd: timer - <https://www.freedesktop.org/software/systemd/man/latest/systemd.timer.html> · `texto:OnStartupSec` `texto:OnUnitInactiveSec` `texto:AccuracySec`

## Front

### React 19.2.4

- React: useState (inicialização tardia, ajuste de estado na renderização) - <https://react.dev/reference/react/useState> · `react#useState`
- React: useRef - <https://react.dev/reference/react/useRef> · `react#useRef`
- React: useEffect - <https://react.dev/reference/react/useEffect> · `react#useEffect`
- React: useLayoutEffect - <https://react.dev/reference/react/useLayoutEffect> · `react#useLayoutEffect`
- React: useEffectEvent - <https://react.dev/reference/react/useEffectEvent> · `react#useEffectEvent`
- React: useId - <https://react.dev/reference/react/useId> · `react#useId`
- React: useCallback - <https://react.dev/reference/react/useCallback> · `react#useCallback`
- React: useMemo - <https://react.dev/reference/react/useMemo> · `react#useMemo`
- React: useContext - <https://react.dev/reference/react/useContext> · `react#useContext`
- React: createContext e provedor - <https://react.dev/reference/react/createContext#provider> · `react#createContext` `texto:.Provider`
- React: hooks próprios - <https://react.dev/learn/reusing-logic-with-custom-hooks> · `texto:export function use` `texto:export const use`
- React: "You Might Not Need an Effect" - <https://react.dev/learn/you-might-not-need-an-effect> · `texto:useEffect(`
- React: reiniciar estado com key - <https://react.dev/learn/preserving-and-resetting-state>
- React: listas e key - <https://react.dev/learn/rendering-lists>
- React: Fragment com key - <https://react.dev/reference/react/Fragment>
- React: lazy - <https://react.dev/reference/react/lazy> · `react#lazy`
- React: Suspense - <https://react.dev/reference/react/Suspense> · `react#Suspense` `texto:<Suspense`
- React: Error Boundary - <https://react.dev/reference/react/Component#catching-rendering-errors-with-an-error-boundary> · `texto:getDerivedStateFromError` `texto:componentDidCatch`
- React: StrictMode - <https://react.dev/reference/react/StrictMode> · `react#StrictMode`
- React: pureza da renderização - <https://react.dev/reference/rules/components-and-hooks-must-be-pure>
- React DOM: createRoot - <https://react.dev/reference/react-dom/client/createRoot> · `react-dom/client#createRoot`
- React DOM: createPortal - <https://react.dev/reference/react-dom/createPortal> · `react-dom#createPortal`
- React DOM: ref como função - <https://react.dev/reference/react-dom/components/common#ref-callback> · `texto:ref={(`
- React DOM: input controlado e não controlado - <https://react.dev/reference/react-dom/components/input>
- React DOM: form e eventos - <https://react.dev/reference/react-dom/components/form> · `react#SyntheticEvent` `texto:React.SubmitEvent` `texto:React.ChangeEvent` `texto:React.SyntheticEvent`

### eslint-plugin-react-hooks 7.1.1, ESLint 10.15, typescript-eslint 8.72.2, sonarjs 4.2.3, Prettier 3.10.1

- eslint-plugin-react-hooks: conjunto recomendado, com as regras do React Compiler - <https://react.dev/reference/eslint-plugin-react-hooks> · `eslint-plugin-react-hooks`
- react-hooks/exhaustive-deps - <https://react.dev/reference/eslint-plugin-react-hooks/lints/exhaustive-deps>
- react-hooks/refs - <https://react.dev/reference/eslint-plugin-react-hooks/lints/refs>
- react-hooks/set-state-in-effect - <https://react.dev/reference/eslint-plugin-react-hooks/lints/set-state-in-effect>
- react-hooks/purity - <https://react.dev/reference/eslint-plugin-react-hooks/lints/purity>
- ESLint: flat config (objetos, files, ignores) - <https://eslint.org/docs/latest/use/configure/configuration-files> · `arquivo:frontend/eslint.config.js` `@eslint/js` `eslint` `globals`
- ESLint: defineConfig e extends - <https://eslint.org/docs/latest/use/configure/configuration-files> · `eslint/config` `texto:defineConfig(`
- ESLint: linterOptions (noInlineConfig) - <https://eslint.org/docs/latest/use/configure/rules> · `texto:noInlineConfig` `texto:reportUnusedDisableDirectives`
- ESLint: regra própria - <https://eslint.org/docs/latest/extend/custom-rules> · `arquivo:frontend/contract-types.mjs`
- ESLint: no-restricted-syntax - <https://eslint.org/docs/latest/rules/no-restricted-syntax> · `texto:no-restricted-syntax`
- ESLint: no-restricted-globals - <https://eslint.org/docs/latest/rules/no-restricted-globals> · `texto:no-restricted-globals`
- ESLint: no-restricted-properties - <https://eslint.org/docs/latest/rules/no-restricted-properties> · `texto:no-restricted-properties`
- typescript-eslint: config() - <https://typescript-eslint.io/packages/typescript-eslint> · `typescript-eslint` `texto:tseslint.config(`
- typescript-eslint: conjuntos compartilhados - <https://typescript-eslint.io/users/configs> · `texto:tseslint.configs.strict`
- typescript-eslint: regras com tipos (projectService) - <https://typescript-eslint.io/getting-started/typed-linting> · `texto:projectService`
- typescript-eslint: regra própria com tipos - <https://typescript-eslint.io/developers/custom-rules> · `arquivo:frontend/contract-types.mjs`
- typescript-eslint: no-magic-numbers - <https://typescript-eslint.io/rules/no-magic-numbers> · `texto:@typescript-eslint/no-magic-numbers`
- eslint-plugin-sonarjs: regras - <https://github.com/SonarSource/SonarJS/blob/master/packages/analysis/src/jsts/rules/README.md> · `eslint-plugin-sonarjs`
- Prettier: opções - <https://prettier.io/docs/options> · `arquivo:*.prettierrc*`
- Prettier: linha de comando - <https://prettier.io/docs/cli>

### TypeScript 5.9.3, Vite 8.3.8, npm, openapi-typescript 7.13

- TypeScript: project references e composite - <https://www.typescriptlang.org/docs/handbook/project-references.html> · `texto:"references"`
- TypeScript: opções do tsconfig (strict, target, lib, jsx) - <https://www.typescriptlang.org/tsconfig/> · `arquivo:*tsconfig*.json`
- TypeScript: isolatedModules - <https://www.typescriptlang.org/tsconfig/isolatedModules.html> · `texto:isolatedModules`
- TypeScript: types - <https://www.typescriptlang.org/tsconfig/types.html> · `texto:"types":`
- TypeScript: noUncheckedIndexedAccess - <https://www.typescriptlang.org/tsconfig/noUncheckedIndexedAccess.html> · `texto:noUncheckedIndexedAccess`
- TypeScript: resolução Bundler - <https://www.typescriptlang.org/docs/handbook/modules/reference.html> · `texto:moduleResolution`
- TypeScript: operador satisfies - <https://www.typescriptlang.org/docs/handbook/release-notes/typescript-4-9.html> · `texto:satisfies`
- Vite: build e divisão por import dinâmico - <https://vite.dev/guide/build> · `arquivo:frontend/vite.config.ts` `vite` `@vitejs/plugin-react` `texto:lazy(`
- Vite: build.target - <https://vite.dev/config/build-options> · `texto:build.target`
- Vite: build.cssCodeSplit - <https://vite.dev/config/build-options> · `texto:cssCodeSplit`
- Vite: TypeScript e JSX - <https://vite.dev/guide/features> · `texto:react-jsx` `texto:vite/client`
- Vite: variáveis de ambiente - <https://vite.dev/guide/env-and-mode> · `texto:import.meta.env` `texto:VITE_` `texto:ImportMetaEnv`
- Vite: servidor de desenvolvimento (host, proxy) - <https://vite.dev/config/server-options> · `arquivo:frontend/vite.config.ts`
- npm: workspaces - <https://docs.npmjs.com/cli/v11/using-npm/workspaces> · `texto:"workspaces"`
- Node: exports do package.json - <https://nodejs.org/docs/latest-v24.x/api/packages.html> · `texto:"exports"`
- TypeScript: API do compilador - <https://github.com/microsoft/TypeScript/wiki/Using-the-Compiler-API> · `typescript#ts`
- openapi-typescript: CLI - <https://openapi-ts.dev/cli> · `texto:openapi-typescript`
- openapi-typescript: preparação do tsconfig - <https://openapi-ts.dev/introduction>

### keycloak-js 26.2.0

- Keycloak JS: init (login-required, PKCE S256) - <https://www.keycloak.org/securing-apps/javascript-adapter> · `keycloak-js` `texto:pkceMethod`
- Keycloak JS: updateToken - <https://www.keycloak.org/securing-apps/javascript-adapter> · `texto:updateToken(`
- Keycloak JS: guarda do token só na memória - <https://www.keycloak.org/securing-apps/javascript-adapter> · `texto:identity.token`
- Keycloak JS: iframe de sessão - <https://www.keycloak.org/securing-apps/javascript-adapter> · `texto:checkLoginIframe`
- Keycloak JS: logout e tokenParsed - <https://www.keycloak.org/securing-apps/javascript-adapter> · `texto:identity.logout` `texto:tokenParsed`

### Plataforma (MDN)

- Fetch - <https://developer.mozilla.org/en-US/docs/Web/API/Fetch_API/Using_Fetch> · `texto:fetch(`
- AbortController - <https://developer.mozilla.org/en-US/docs/Web/API/AbortController> · `texto:new AbortController`
- AbortSignal.any - <https://developer.mozilla.org/en-US/docs/Web/API/AbortSignal/any_static> · `texto:AbortSignal.any`
- AbortSignal.timeout - <https://developer.mozilla.org/en-US/docs/Web/API/AbortSignal/timeout_static> · `texto:AbortSignal.timeout`
- AbortSignal.throwIfAborted - <https://developer.mozilla.org/en-US/docs/Web/API/AbortSignal/throwIfAborted> · `texto:throwIfAborted`
- <dialog> e showModal - <https://developer.mozilla.org/en-US/docs/Web/API/HTMLDialogElement/showModal> · `texto:<dialog` `texto:showModal`
- inert - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Global_attributes/inert> · `texto:.inert`
- History: pushState - <https://developer.mozilla.org/en-US/docs/Web/API/History/pushState> · `texto:history.pushState`
- History: replaceState - <https://developer.mozilla.org/en-US/docs/Web/API/History/replaceState> · `texto:history.replaceState`
- History: go - <https://developer.mozilla.org/en-US/docs/Web/API/History/go> · `texto:history.go`
- History: state - <https://developer.mozilla.org/en-US/docs/Web/API/History/state> · `texto:history.state`
- popstate - <https://developer.mozilla.org/en-US/docs/Web/API/Window/popstate_event> · `texto:"popstate"`
- beforeunload - <https://developer.mozilla.org/en-US/docs/Web/API/Window/beforeunload_event> · `texto:"beforeunload"`
- MutationObserver - <https://developer.mozilla.org/en-US/docs/Web/API/MutationObserver/observe> · `texto:new MutationObserver`
- URLSearchParams - <https://developer.mozilla.org/en-US/docs/Web/API/URLSearchParams> · `texto:URLSearchParams`
- URL - <https://developer.mozilla.org/en-US/docs/Web/API/URL> · `texto:new URL(`
- FormData - <https://developer.mozilla.org/en-US/docs/Web/API/FormData> · `texto:new FormData`
- FileReader - <https://developer.mozilla.org/en-US/docs/Web/API/FileReader/readAsDataURL> · `texto:new FileReader`
- sessionStorage - <https://developer.mozilla.org/en-US/docs/Web/API/Window/sessionStorage> · `texto:sessionStorage`
- Storage.setItem - <https://developer.mozilla.org/en-US/docs/Web/API/Storage/setItem> · `texto:sessionStorage.setItem` `texto:localStorage.setItem`
- localStorage - <https://developer.mozilla.org/en-US/docs/Web/API/Window/localStorage> · `texto:localStorage`
- matchMedia - <https://developer.mozilla.org/en-US/docs/Web/API/Window/matchMedia> · `texto:matchMedia`
- prefers-reduced-motion - <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/At-rules/@media/prefers-reduced-motion> · `texto:prefers-reduced-motion`
- CSS: :has() - <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Selectors/:has> · `texto::has(`
- CSS: clamp() - <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Values/clamp> · `texto:clamp(`
- CSP: frame-ancestors - <https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/frame-ancestors> · `texto:frame-ancestors`
- Web Animations: Element.animate - <https://developer.mozilla.org/en-US/docs/Web/API/Element/animate> · `texto:.animate(` `texto:.finished`
- scrollIntoView - <https://developer.mozilla.org/en-US/docs/Web/API/Element/scrollIntoView> · `texto:scrollIntoView`
- focus com preventScroll - <https://developer.mozilla.org/en-US/docs/Web/API/HTMLElement/focus>
- visibilitychange - <https://developer.mozilla.org/en-US/docs/Web/API/Document/visibilitychange_event> · `texto:"visibilitychange"` `texto:visibilityState`
- Evento focus da janela - <https://developer.mozilla.org/en-US/docs/Web/API/Window/focus_event>
- setInterval - <https://developer.mozilla.org/en-US/docs/Web/API/Window/setInterval> · `texto:setInterval`
- setTimeout - <https://developer.mozilla.org/en-US/docs/Web/API/Window/setTimeout> · `texto:window.setTimeout`
- requestAnimationFrame - <https://developer.mozilla.org/en-US/docs/Web/API/Window/requestAnimationFrame> · `texto:requestAnimationFrame`
- crypto.randomUUID - <https://developer.mozilla.org/en-US/docs/Web/API/Crypto/randomUUID> · `texto:crypto.randomUUID`
- structuredClone - <https://developer.mozilla.org/en-US/docs/Web/API/Window/structuredClone> · `texto:structuredClone`
- Validação nativa de formulário - <https://developer.mozilla.org/en-US/docs/Web/HTML/Guides/Constraint_validation> · `texto:noValidate`
- setCustomValidity - <https://developer.mozilla.org/en-US/docs/Web/API/HTMLInputElement/setCustomValidity> · `texto:setCustomValidity`
- reportValidity - <https://developer.mozilla.org/en-US/docs/Web/API/HTMLInputElement/reportValidity> · `texto:reportValidity`
- requestSubmit - <https://developer.mozilla.org/en-US/docs/Web/API/HTMLFormElement/requestSubmit> · `texto:requestSubmit`
- Range.getBoundingClientRect - <https://developer.mozilla.org/en-US/docs/Web/API/Range/getBoundingClientRect> · `texto:createRange`
- performance.now - <https://developer.mozilla.org/en-US/docs/Web/API/Performance/now> · `texto:performance.now`
- window.print - <https://developer.mozilla.org/en-US/docs/Web/API/Window/print> · `texto:window.print`
- Intl.NumberFormat - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Intl/NumberFormat> · `texto:Intl.NumberFormat` `texto:toLocaleString`
- Intl.DateTimeFormat - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Intl/DateTimeFormat> · `texto:Intl.DateTimeFormat`
- Intl.ListFormat - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Intl/ListFormat> · `texto:Intl.ListFormat`
- Intl.Collator - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Intl/Collator> · `texto:Intl.Collator`
- BigInt - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/BigInt> · `texto:BigInt(`
- JSON.stringify com substituição - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON/stringify> · `arquivo:*shared/src/api/http.ts`
- Object.hasOwn - <https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Object/hasOwn> · `texto:Object.hasOwn`
- Link em outra aba: <a target> e rel="noopener" - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/a> · `texto:target="_blank"`
- <output> - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/output> · `texto:<output`
- <datalist> - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/datalist> · `texto:<datalist`
- <progress> - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/progress> · `texto:<progress`
- <details> - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/details> · `texto:<details`
- <fieldset> - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/fieldset> · `texto:<fieldset`
- meta color-scheme - <https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/meta/name/color-scheme> · `texto:color-scheme`

### Acessibilidade (WAI-ARIA APG, WCAG 2.2)

- APG: abas - <https://www.w3.org/WAI/ARIA/apg/patterns/tabs/> · `texto:role="tablist"` `texto:role="tab"` `texto:role="tabpanel"` `texto:aria-selected`
- APG: diálogo modal - <https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/>
- APG: combobox - <https://www.w3.org/WAI/ARIA/apg/patterns/combobox/> · `texto:role="combobox"` `arquivo:*ItemSearch.tsx`
- APG: mostrar e esconder - <https://www.w3.org/WAI/ARIA/apg/patterns/disclosure/> · `texto:aria-expanded` `texto:aria-controls`
- APG: alerta - <https://www.w3.org/WAI/ARIA/apg/patterns/alert/> · `texto:role="alert"`
- Regiões vivas - <https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Guides/Live_regions> · `texto:aria-live` `texto:role="status"`
- WCAG 4.1.3, mensagens de situação - <https://www.w3.org/WAI/WCAG22/Understanding/status-messages.html>
- aria-invalid - <https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Attributes/aria-invalid> · `texto:aria-invalid`
- aria-current - <https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Attributes/aria-current> · `texto:aria-current`
- WCAG G1: pular para o conteúdo - <https://www.w3.org/WAI/WCAG22/Techniques/general/G1> · `texto:skip-link`

### Outros

- React: tipos com TypeScript - <https://react.dev/learn/typescript> · `react`
- React DOM: flushSync - <https://react.dev/reference/react-dom/flushSync> · `react-dom#flushSync`

## Testes e ferramentas

- JUnit: anotações e ciclo de vida - <https://docs.junit.org/6.0.3/writing-tests/annotations.html> · `org.junit.jupiter.api`
- JUnit: instância por método - <https://docs.junit.org/6.0.3/writing-tests/test-instance-lifecycle.html>
- JUnit: tags e filtro por suíte - <https://docs.junit.org/6.0.3/writing-tests/tagging-and-filtering.html> · `org.junit.jupiter.api.Tag`
- JUnit: asserções (inclui as de Kotlin) - <https://docs.junit.org/6.0.3/writing-tests/assertions.html> · `org.junit.jupiter.api.Assertions` `org.junit.jupiter.api.assertThrows` `org.junit.jupiter.api.assertDoesNotThrow`
- JUnit: suposições - <https://docs.junit.org/6.0.3/writing-tests/assumptions.html> · `org.junit.jupiter.api.Assumptions`
- JUnit: execução condicional - <https://docs.junit.org/6.0.3/writing-tests/conditional-test-execution.html> · `org.junit.jupiter.api.condition`
- JUnit: @TempDir - <https://docs.junit.org/6.0.3/writing-tests/built-in-extensions.html> · `org.junit.jupiter.api.io`
- Gradle: tarefa test - <https://docs.gradle.org/9.1.0/dsl/org.gradle.api.tasks.testing.Test.html>
- Gradle: failOnNoDiscoveredTests - <https://docs.gradle.org/9.1.0/javadoc/org/gradle/api/tasks/testing/AbstractTestTask.html> · `texto:failOnNoDiscoveredTests`
- Gradle: entradas de tarefa e UP-TO-DATE - <https://docs.gradle.org/9.1.0/userguide/incremental_build.html> · `arquivo:*RepoFiles.kt` `texto:inputs.files` `texto:CommandLineArgumentProvider`
- Spring: contêiner montado no teste (AnnotationConfigApplicationContext) - <https://docs.spring.io/spring-framework/reference/7.0/core/beans/java/instantiating-container.html> · `org.springframework.context.annotation.AnnotationConfigApplicationContext`
- Spring: cache de contexto - <https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/ctx-management/caching.html> · `org.springframework.test.context`
- Spring: ContextCustomizer - <https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/ctx-management/context-customizers.html> · `org.springframework.test.context.ContextCustomizer` `org.springframework.test.context.ContextCustomizerFactory`
- Spring: TestExecutionListener - <https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/tel-config.html> · `org.springframework.test.context.TestExecutionListener`
- Spring: transação do teste - <https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/tx.html>
- Spring: ouvinte depois do commit - <https://docs.spring.io/spring-framework/reference/7.0/data-access/transaction/event.html>
- Spring: eventos gravados no teste - <https://docs.spring.io/spring-framework/reference/7.0/testing/testcontext-framework/application-events.html> · `org.springframework.test.context.event`
- Spring: @MockitoBean - <https://docs.spring.io/spring-framework/reference/7.0/testing/annotations/integration-spring/annotation-mockitobean.html> · `org.springframework.test.context.bean`
- Spring: MockMvc - <https://docs.spring.io/spring-framework/reference/7.0/testing/mockmvc.html> · `org.springframework.test.web.servlet.MockMvc` `org.springframework.test.web.servlet.request`
- Spring: DSL Kotlin do MockMvc - <https://docs.spring.io/spring-framework/docs/current/kdoc-api/spring-test/org.springframework.test.web.servlet/index.html> · `org.springframework.test.web.servlet`
- Spring: requisição assíncrona no MockMvc - <https://docs.spring.io/spring-framework/reference/7.0/testing/mockmvc/hamcrest/async-requests.html> · `texto:asyncDispatch`
- Spring: objetos simulados de servlet - <https://docs.spring.io/spring-framework/reference/7.0/testing/unit.html> · `org.springframework.mock.web`
- Boot: @SpringBootTest - <https://docs.spring.io/spring-boot/4.0/reference/testing/spring-boot-applications.html> · `org.springframework.boot.test.context.SpringBootTest`
- Boot: @AutoConfigureMockMvc - <https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/webmvc/test/autoconfigure/AutoConfigureMockMvc.html> · `org.springframework.boot.webmvc.test`
- Boot: @TestConfiguration - <https://docs.spring.io/spring-boot/4.0/api/java/org/springframework/boot/test/context/TestConfiguration.html> · `org.springframework.boot.test.context.TestConfiguration`
- Boot: ApplicationContextRunner - <https://docs.spring.io/spring-boot/4.0/reference/features/developing-auto-configuration.html> · `org.springframework.boot.test.context.runner`
- Spring Security Test: jwt() - <https://docs.spring.io/spring-security/reference/7.0/servlet/test/mockmvc/oauth2.html> · `org.springframework.security.test`
- ArchUnit: importador e opções - <https://www.archunit.org/userguide/html/000_Index.html#_importing_classes> · `com.tngtech.archunit.core`
- ArchUnit: regras, fatias e "should" vazio - <https://www.archunit.org/userguide/html/000_Index.html#_fail_rules_on_empty_should> · `com.tngtech.archunit.lang` `com.tngtech.archunit.library`
- ArchUnit: bytecode aceito - <https://github.com/TNG/ArchUnit/releases/tag/v1.4.1>
- Mockito: simular, combinar e verificar - <https://javadoc.io/static/org.mockito/mockito-core/5.20.0/org.mockito/org/mockito/Mockito.html> · `org.mockito`
- Mockito: agente no Java 21+ - <https://javadoc.io/static/org.mockito/mockito-core/5.20.0/org.mockito/org/mockito/Mockito.html#0.3> · `texto:-javaagent`
- Pitest: mutadores - <https://pitest.org/quickstart/mutators/> · `texto:mutators`
- Vitest: configuração e ambiente - <https://vitest.dev/config/environment> · `vitest/config` `arquivo:frontend/vitest.config.ts`
- Vitest: setupFiles - <https://vitest.dev/config/setupfiles> · `arquivo:frontend/tests/support/setup.ts`
- Vitest: globals desligado - <https://vitest.dev/config/globals>
- Vitest: testTimeout - <https://vitest.dev/config/testtimeout>
- Vitest: only barrado no CI - <https://vitest.dev/config/allowonly>
- Vitest: cobertura v8 - <https://vitest.dev/config/coverage>
- Vitest: relatórios - <https://vitest.dev/guide/reporters>
- Vitest: test, it, test.each, ganchos - <https://vitest.dev/api/test> · `vitest`
- Vitest: expect e casadores assimétricos - <https://vitest.dev/api/expect> · `vitest#expect`
- Vitest: vi.fn e vi.spyOn - <https://vitest.dev/api/mock> · `texto:vi.spyOn`
- Vitest: restaurar simulações - <https://vitest.dev/config/restoremocks> · `texto:vi.restoreAllMocks` `texto:mockRestore`
- Vitest: trocar globais - <https://vitest.dev/guide/mocking/globals> · `texto:vi.stubGlobal`
- Vitest: trocar módulos - <https://vitest.dev/guide/mocking/modules> · `texto:vi.mock(` `texto:vi.doMock(`
- Vitest: relógio falso - <https://vitest.dev/guide/mocking/timers> · `texto:vi.useFakeTimers` `texto:vi.setSystemTime`
- Vitest: vi.waitFor - <https://vitest.dev/api/vi> · `vitest#vi`
- Vitest: vi.dynamicImportSettled - <https://vitest.dev/api/vi#vi-dynamicimportsettled> · `texto:vi.dynamicImportSettled`
- Testing Library: render, renderHook, cleanup - <https://testing-library.com/docs/react-testing-library/api/> · `@testing-library/react`
- Testing Library: preparo sem globals - <https://testing-library.com/docs/react-testing-library/setup/>
- Testing Library: instalação e par obrigatório - <https://testing-library.com/docs/react-testing-library/intro/>
- Testing Library: prioridade das consultas - <https://testing-library.com/docs/queries/about/> · `@testing-library/react#screen` `@testing-library/react#within`
- Testing Library: ByRole e hidden - <https://testing-library.com/docs/queries/byrole/> · `texto:hidden: true`
- Testing Library: findBy e waitFor - <https://testing-library.com/docs/dom-testing-library/api-async/> · `@testing-library/react#waitFor` `texto:.findBy`
- Testing Library: configure - <https://testing-library.com/docs/dom-testing-library/api-configuration/> · `@testing-library/react#configure`
- Testing Library: fireEvent - <https://testing-library.com/docs/dom-testing-library/api-events/> · `@testing-library/react#fireEvent`
- React: act - <https://react.dev/reference/react/act> · `@testing-library/react#act`
- jsdom: o que não faz (leiaute, navegação) - <https://github.com/jsdom/jsdom/blob/main/README.md> · `arquivo:frontend/tests/support/setup.ts`
- Playwright: configuração - <https://playwright.dev/docs/test-configuration> · `@playwright/test#defineConfig` `arquivo:frontend/*playwright.config.ts`
- Playwright: localizadores - <https://playwright.dev/docs/locators> · `@playwright/test#Locator` `@playwright/test#Page`
- Playwright: isVisible() e all() - <https://playwright.dev/docs/api/class-locator> · `texto:.isVisible()` `texto:.all()`
- Playwright: asserções que esperam - <https://playwright.dev/docs/test-assertions> · `@playwright/test#expect`
- Playwright: acessibilidade com axe - <https://playwright.dev/docs/accessibility-testing> · `@axe-core/playwright`
- Playwright: requisições de API - <https://playwright.dev/docs/api-testing> · `@playwright/test#APIRequestContext` `@playwright/test#APIResponse` `texto:page.request`
- Playwright: toBeOK - <https://playwright.dev/docs/api/class-apiresponseassertions> · `texto:toBeOK`
- Playwright: rede - <https://playwright.dev/docs/network> · `texto:page.route` `texto:waitForResponse` `texto:waitForRequest`
- Playwright: contextos isolados - <https://playwright.dev/docs/browser-contexts> · `texto:browser.newContext`
- Playwright: emulação - <https://playwright.dev/docs/emulation> · `texto:setViewportSize` `texto:emulateMedia` `texto:test.use(`
- Playwright: capturas - <https://playwright.dev/docs/screenshots> · `texto:.screenshot(`
- Playwright: rastro - <https://playwright.dev/docs/trace-viewer>
- Playwright: marcas e testes lentos - <https://playwright.dev/docs/test-annotations> · `@playwright/test#test`
- Playwright: limites de tempo - <https://playwright.dev/docs/test-timeouts> · `texto:test.setTimeout`
- Playwright: test.step - <https://playwright.dev/docs/api/class-test> · `texto:test.step(`
- Playwright: paralelismo - <https://playwright.dev/docs/test-parallel>
- Playwright: relatórios - <https://playwright.dev/docs/test-reporters>
- Playwright: envio de arquivo - <https://playwright.dev/docs/input> · `texto:setInputFiles`
- Stryker: configuração - <https://stryker-mutator.io/docs/stryker-js/configuration/> · `arquivo:frontend/stryker.config.json` `arquivo:frontend/mutation.mjs`
- Stryker: executor do Vitest - <https://stryker-mutator.io/docs/stryker-js/vitest-runner/> · `arquivo:frontend/stryker.config.json`
- Hamcrest - <https://hamcrest.org/JavaHamcrest/tutorial> · `org.hamcrest`
- Node: fs - <https://nodejs.org/docs/latest-v24.x/api/fs.html> · `node:fs`
- Node: path - <https://nodejs.org/docs/latest-v24.x/api/path.html> · `node:path`
- Node: crypto - <https://nodejs.org/docs/latest-v24.x/api/crypto.html> · `node:crypto`
- Node: child_process - <https://nodejs.org/docs/latest-v24.x/api/child_process.html> · `node:child_process`
- Node: util - <https://nodejs.org/docs/latest-v24.x/api/util.html> · `node:util`
- Node: os - <https://nodejs.org/docs/latest-v24.x/api/os.html> · `node:os`
