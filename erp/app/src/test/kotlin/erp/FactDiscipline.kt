package erp

import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import org.aopalliance.intercept.MethodInterceptor
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.aop.Advisor
import org.springframework.aop.support.DefaultPointcutAdvisor
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.BeanDefinition
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Role
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DelegatingDataSource
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.Statement
import java.util.UUID
import javax.sql.DataSource

/** Linhas gravadas pela thread e o caso de uso em andamento nela. */
private val written = ThreadLocal.withInitial { 0L }
private val running = ThreadLocal<UseCase?>()

private const val DRAFT = "o rascunho só interessa a quem o edita; a publicação da ficha é que avisa"

/** Os casos de uso que gravam e não publicam de propósito, com o motivo. */
private val SILENT = mapOf(
    "SheetService.create" to DRAFT,
    "SheetService.edit" to DRAFT,
    "SheetService.removeDraft" to DRAFT,
    "ItemSheetService.create" to DRAFT,
    "ItemSheetService.edit" to DRAFT,
    "ItemSheetService.removeDraft" to DRAFT,
    "ConversionService.convert" to DRAFT,
    "DenialAudit.record" to "a negativa fica na auditoria, e nada da fábrica mudou",
    "PartOfferService.offer" to "a oferta sai da fila sem OS à espera da peça; com OS, ela publica (ExcessStockFlowTest confere)",
    "SalesService.correctOpening" to "corrigir para o mesmo valor não muda o saldo; com outro, ela publica (EntryIntegrityTest confere)",
)

private class UseCase(val start: Long) {
    var fact: Any? = null
    var first = 0L
    var last = 0L
}

/**
 * Disciplina dos fatos (glossário), conferida em todo caso de uso que os testes de integração exercitam: um fato só é
 * publicado depois de uma gravação do próprio caso de uso, e nada é gravado depois do último fato. Uma repetição
 * idempotente não grava, logo não publica. O caso de uso que gravou sem publicar reprova, salvo os de [SILENT] e o que exige a
 * transação de quem chama (`MANDATORY`), porque quem publica é quem chama. Quem esquecer o fato ou a ordem num comando novo vê
 * qualquer teste dele falhar.
 */
@Configuration
class FactDiscipline {
    @EventListener
    fun published(event: Any) {
        if (event !is PlantEvent && event !is CatalogChanged) return
        val useCase = running.get() ?: return
        if (useCase.fact == null) useCase.first = written.get()
        useCase.fact = event
        useCase.last = written.get()
    }

    /**
     * Cerca o caso de uso mais externo (`@Transactional` da camada de aplicação) e confere os fatos ao sair sem erro. A
     * transação própria (`REQUIRES_NEW`, como a reserva automática depois do commit de quem publicou) é outro caso de uso: as
     * gravações dela não contam para o de fora.
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    fun factDisciplineAdvisor(): Advisor = DefaultPointcutAdvisor(
        AnnotationMatchingPointcut(null, Transactional::class.java, true),
        MethodInterceptor { call ->
            val outer = running.get()
            val propagation = AnnotatedElementUtils.findMergedAnnotation(call.method, Transactional::class.java)?.propagation
            if (outer != null && propagation != Propagation.REQUIRES_NEW) return@MethodInterceptor call.proceed()
            val before = written.get()
            val useCase = UseCase(before)
            running.set(useCase)
            var after = before
            val result = try {
                call.proceed()
            } finally {
                running.set(outer)
                after = written.get()
                if (outer != null) written.set(before)
            }
            val fact = useCase.fact
            val name = "${call.method.declaringClass.simpleName}.${call.method.name.substringBefore('-')}"
            if (fact == null) {
                val silent = after == before || propagation == Propagation.MANDATORY || name in SILENT
                check(silent) { "$name gravou sem publicar um fato: quem espera por ele não saberia" }
            } else {
                check(useCase.first > useCase.start) { "${call.method.name} publicou $fact sem gravar antes: uma repetição não publica" }
                check(useCase.last == after) { "${call.method.name} gravou depois de publicar $fact" }
            }
            result
        },
    )
}

/** A repetição não troca nada: `... on duplicate key update plant_id=values(plant_id)`. O banco conta a linha mesmo assim. */
private const val SAME_KEY = """[\s\S]*\bon duplicate key update (\w+_id)=(?:values\(\1\)|\1)\s*$"""

/** As tabelas em que a linha é a trava: o `insert` só leva a chave, e nenhum dado da fábrica muda. */
private val rowLock = Regex(
    """^\s*insert into (?:catalog_lock|plant_lock|finished_stock|piece_account)\((?:\w+_id,?)+\)$SAME_KEY""",
    RegexOption.IGNORE_CASE,
)

/**
 * A conta do material se abre e se trava no mesmo comando. A conta nova grava dado, a cópia do cadastro, mas nasce sem saldo, e
 * quem a abre lança o movimento, que conta. A repetição passa pelo mesmo comando sem mudar nada, e o banco conta as duas igual.
 */
private val openedAccount = Regex(
    """^\s*insert into stock_account\(plant_id,material_id,material_code,material_name,unit_id,unit_code\)$SAME_KEY""",
    RegexOption.IGNORE_CASE,
)

private fun locksOnly(sql: String?) = sql != null && (rowLock.containsMatchIn(sql) || openedAccount.containsMatchIn(sql))

/**
 * Conta as linhas que cada `executeUpdate` e `executeBatch` alteram, embrulhando as conexões do `DataSource`. A trava
 * da linha e a conta do material aberta ([locksOnly]) não contam.
 */
@Component
class WriteCounter : BeanPostProcessor {
    override fun postProcessAfterInitialization(bean: Any, beanName: String): Any = if (bean is DataSource) Counting(bean) else bean

    private class Counting(target: DataSource) : DelegatingDataSource(target) {
        override fun getConnection(): Connection = proxy(super.getConnection()) { statement, sql ->
            when (statement) {
                is PreparedStatement -> if (locksOnly(sql)) statement else proxy<PreparedStatement>(statement) { rows, _ -> count(rows) }
                is Statement -> proxy<Statement>(statement) { rows, own -> if (locksOnly(own)) rows else count(rows) }
                else -> statement
            }
        }

        private fun count(rows: Any?): Any? {
            when (rows) {
                is Int -> written.set(written.get() + rows)
                is Long -> written.set(written.get() + rows)
                is IntArray -> written.set(written.get() + rows.count { it != 0 })
            }
            return rows
        }

        /** Repassa a chamada e a exceção original, para a tradução de erros do Spring continuar igual. */
        private inline fun <reified T : Any> proxy(target: T, crossinline after: (Any?, String?) -> Any?): T {
            val handler = InvocationHandler { _, method, args ->
                val result = try {
                    method.invoke(target, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
                val counts = listOf("createStatement", "prepare", "execute").any(method.name::startsWith)
                if (counts) after(result, args?.firstOrNull() as? String) else result
            }
            return Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java), handler) as T
        }
    }
}

private val fact = CatalogChanged(GroupId("ensaio"))

private fun JdbcTemplate.write() = UUID.randomUUID().toString().let { update("insert into business_group values(?,?)", it, it) }

/** Casos de uso de ensaio em transação própria (`REQUIRES_NEW`), chamados de dentro de outro caso de uso. */
@Component
class OwnFactRehearsal(private val events: ApplicationEventPublisher, private val db: JdbcTemplate) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun writeThenPublish() {
        db.write()
        events.publishEvent(fact)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun publishWithoutWriting() = events.publishEvent(fact)
}

/** Casos de uso de ensaio, com a ordem certa e as duas erradas, e os que chamam um caso de uso em transação própria. */
@Component
class FactRehearsal(private val events: ApplicationEventPublisher, private val db: JdbcTemplate, private val own: OwnFactRehearsal) {
    private fun write() = db.write()

    @Transactional
    fun writeThenPublish() {
        write()
        events.publishEvent(fact)
    }

    @Transactional
    fun publishWithoutWriting() = events.publishEvent(fact)

    @Transactional
    fun writeWithoutPublishing() {
        write()
    }

    /** O `insert` que grava dado uma vez só tem a forma da trava, mas grava. */
    @Transactional
    fun writeOnceWithoutPublishing() {
        db.update(
            """insert into plant(id,group_id,name) select id,group_id,name from plant order by id limit 1
            on duplicate key update group_id=values(group_id)""",
        )
    }

    /** A trava da linha não é gravação: a repetição que só trava não publica nem precisa. */
    @Transactional
    fun onlyLock(publishes: Boolean) {
        db.update("insert into catalog_lock(group_id) select min(id) from business_group on duplicate key update group_id=group_id")
        if (publishes) events.publishEvent(fact)
    }

    @Transactional
    fun writeAfterPublishing() {
        writeThenPublish()
        write()
    }

    /** O caso de uso próprio grava e publica; as gravações dele não contam para este, que grava e publica depois. */
    @Transactional
    fun aroundOwnThatWritesThenPublishes() {
        own.writeThenPublish()
        writeThenPublish()
    }

    @Transactional
    fun aroundOwnThatPublishesWithoutWriting() {
        write()
        own.publishWithoutWriting()
    }
}

/** Prova que a conferência está ligada: sem isto, um erro na montagem do proxy deixaria todos os testes verdes. */
@SpringBootTest
class FactDisciplineTest @Autowired constructor(private val rehearsal: FactRehearsal) {
    @Test fun factsNeedAWriteBeforeAndNoneAfter() {
        rehearsal.writeThenPublish()
        assertTrue("sem gravar antes" in assertThrows<IllegalStateException> { rehearsal.publishWithoutWriting() }.message.orEmpty())
        assertTrue("gravou depois" in assertThrows<IllegalStateException> { rehearsal.writeAfterPublishing() }.message.orEmpty())
    }

    @Test fun aWriteWithoutAFactIsRefused() {
        rehearsal.onlyLock(publishes = false)
        assertTrue("sem publicar" in assertThrows<IllegalStateException> { rehearsal.writeWithoutPublishing() }.message.orEmpty())
        assertTrue("sem publicar" in assertThrows<IllegalStateException> { rehearsal.writeOnceWithoutPublishing() }.message.orEmpty())
        assertTrue("sem gravar antes" in assertThrows<IllegalStateException> { rehearsal.onlyLock(publishes = true) }.message.orEmpty())
    }

    /** O caso de uso em transação própria é conferido sozinho, chamado direto (não por listener, que só loga a falha). */
    @Test fun anOwnTransactionIsItsOwnUseCase() {
        rehearsal.aroundOwnThatWritesThenPublishes()
        val refused = assertThrows<IllegalStateException> { rehearsal.aroundOwnThatPublishesWithoutWriting() }
        assertTrue("sem gravar antes" in refused.message.orEmpty())
    }
}
