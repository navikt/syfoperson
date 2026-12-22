package no.nav.syfo

import com.typesafe.config.ConfigFactory
import io.ktor.server.application.*
import io.ktor.server.config.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import no.nav.syfo.application.ApplicationState
import no.nav.syfo.application.Environment
import no.nav.syfo.application.api.apiModule
import no.nav.syfo.application.cache.ValkeyStore
import no.nav.syfo.client.aareg.AaregClient
import no.nav.syfo.client.aap.AapClient
import no.nav.syfo.client.tiltakshistorikk.TiltakshistorikkClient
import no.nav.syfo.person.personident.PersonidentService
import no.nav.syfo.client.azuread.AzureAdClient
import no.nav.syfo.client.kodeverk.KodeverkClient
import no.nav.syfo.client.krr.KRRClient
import no.nav.syfo.client.pdl.PdlClient
import no.nav.syfo.client.skjermedepersonerpip.SkjermedePersonerPipClient
import no.nav.syfo.client.ssb.SsbClient
import no.nav.syfo.client.veiledertilgang.VeilederTilgangskontrollClient
import no.nav.syfo.client.wellknown.getWellKnown
import org.slf4j.LoggerFactory
import redis.clients.jedis.ConnectionPoolConfig
import redis.clients.jedis.DefaultJedisClientConfig
import redis.clients.jedis.HostAndPort
import redis.clients.jedis.RedisClient
import redis.clients.jedis.SslOptions

const val applicationPort = 8080

fun main() {
    val applicationState = ApplicationState()
    val environment = Environment()
    val valkeyConfig = environment.valkeyConfig
    val cache = ValkeyStore(
        RedisClient.builder()
            .hostAndPort(HostAndPort(valkeyConfig.host, valkeyConfig.port))
            .poolConfig(
                ConnectionPoolConfig().also {
                    it.maxTotal = 32 // default is 8
                    it.maxIdle = 32 // default is 8
                    it.minIdle = 16 // default is 0
                }
            )
            .clientConfig(
                DefaultJedisClientConfig.builder()
                    .autoNegotiateProtocol(false)
                    .apply {
                        if (valkeyConfig.ssl) {
                            sslOptions(SslOptions.defaults())
                        }
                    }
                    .user(valkeyConfig.valkeyUsername)
                    .password(valkeyConfig.valkeyPassword)
                    .database(valkeyConfig.valkeyDB)
                    .build(),
            )
            .build(),
    )
    val azureAdClient = AzureAdClient(
        azureAppClientId = environment.azureAppClientId,
        azureAppClientSecret = environment.azureAppClientSecret,
        azureOpenidConfigTokenEndpoint = environment.azureOpenidConfigTokenEndpoint,
        valkeyStore = cache,
    )
    val krrClient = KRRClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.krrUrl,
        clientId = environment.krrClientId,
    )
    val pdlClient = PdlClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.pdlUrl,
        clientId = environment.pdlClientId,
    )
    val skjermedePersonerPipClient = SkjermedePersonerPipClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.skjermedePersonerPipUrl,
        clientId = environment.skjermedePersonerPipClientId,
    )
    val veilederTilgangskontrollClient = VeilederTilgangskontrollClient(
        azureAdClient = azureAdClient,
        baseUrl = environment.istilgangskontrollUrl,
        clientId = environment.istilgangskontrollClientId,
    )
    val kodeverkClient = KodeverkClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.kodeverkUrl,
        clientId = environment.kodeverkClientId,
    )

    val aaregClient = AaregClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.aaregUrl,
        clientId = environment.aaregClientId,
    )
    val aapClient = AapClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        baseUrl = environment.aapApiInternUrl,
        clientId = environment.aapApiInternClientId,
    )
    val tiltakshistorikkClient = TiltakshistorikkClient(
        azureAdClient = azureAdClient,
        valkeyStore = cache,
        personidentService = PersonidentService(pdlClient = pdlClient),
        baseUrl = environment.tiltakshistorikkUrl,
        clientId = environment.tiltakshistorikkClientId,
    )
    val ssbClient = SsbClient(
        valkeyStore = cache,
        baseUrl = environment.ssbUrl,
    )

    val applicationEngineEnvironment = applicationEnvironment {
        log = LoggerFactory.getLogger("ktor.application")
        config = HoconApplicationConfig(ConfigFactory.load())
    }
    val server = embeddedServer(
        Netty,
        environment = applicationEngineEnvironment,
        configure = {
            connector {
                port = applicationPort
            }
            connectionGroupSize = 8
            workerGroupSize = 8
            callGroupSize = 16
        },
        module = {
            val wellKnownInternalAzureAD = getWellKnown(
                wellKnownUrl = environment.azureAppWellKnownUrl
            )
            apiModule(
                applicationState = applicationState,
                environment = environment,
                wellKnownInternalAzureAD = wellKnownInternalAzureAD,
                krrClient = krrClient,
                pdlClient = pdlClient,
                skjermedePersonerPipClient = skjermedePersonerPipClient,
                kodeverkClient = kodeverkClient,
                veilederTilgangskontrollClient = veilederTilgangskontrollClient,
                aaregClient = aaregClient,
                aapClient = aapClient,
                tiltakshistorikkClient = tiltakshistorikkClient,
                ssbClient = ssbClient,
            )
            monitor.subscribe(ApplicationStarted) { application ->
                applicationState.ready = true
                application.environment.log.info("Application is ready, running Java VM ${Runtime.version()}")
            }
        }
    )

    Runtime.getRuntime().addShutdownHook(
        Thread {
            applicationState.ready = false
        }
    )

    server.start(wait = true)
}
