package erp

import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.context.annotation.Bean
import java.time.Clock

@SpringBootApplication
class Application {
    /** Relógio da aplicação em UTC. Os testes podem substituí-lo para fixar o instante dos registros. */
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}

fun main(args: Array<String>) {
    SpringApplication.run(arrayOf<Class<*>>(Application::class.java), args)
}
