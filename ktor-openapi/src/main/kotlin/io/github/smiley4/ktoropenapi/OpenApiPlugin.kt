package io.github.smiley4.ktoropenapi

import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.smiley4.ktoropenapi.builder.OpenApiSpecBuilder
import io.github.smiley4.ktoropenapi.builder.route.RouteCollector
import io.github.smiley4.ktoropenapi.builder.route.RouteMeta
import io.github.smiley4.ktoropenapi.config.OpenApiPluginConfig
import io.github.smiley4.ktoropenapi.config.OutputFormat
import io.github.smiley4.ktoropenapi.config.RouteConfig
import io.github.smiley4.ktoropenapi.data.OpenApiPluginData
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationPlugin
import io.ktor.server.application.ApplicationStarted
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.MonitoringEvent
import io.ktor.server.application.plugin
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingRoot
import io.ktor.server.routing.get
import io.ktor.util.AttributeKey

private val logger = KotlinLogging.logger {}

private val STATE_KEY = AttributeKey<OpenApiApplicationState>("io.github.smiley4.ktoropenapi.OpenApiApplicationState")


internal class OpenApiApplicationState {

    var config: OpenApiPluginData = OpenApiPluginData.DEFAULT

    val webhooks = mutableMapOf<String, Pair<HttpMethod, RouteConfig>>()

    val openApiSpecs = mutableMapOf<String, Pair<String, OutputFormat>>()

}


/**
 * Provides the [OpenApiApplicationState] scoped to this [Application], creating it on first access.
 */
internal fun Application.openApiState(): OpenApiApplicationState =
    attributes.computeIfAbsent(STATE_KEY) { OpenApiApplicationState() }


/**
 * Resolves the [Application] that owns this [Route], by walking up to the root of the routing tree.
 */
internal fun Route.openApiApplication(): Application {
    var route = this
    while (route.parent != null) {
        route = route.parent!!
    }
    return (route as RoutingRoot).application
}


/**
 * The OpenAPI Ktor Plugin
 */
val OpenApi: ApplicationPlugin<OpenApiPluginConfig> = createApplicationPlugin("OpenApi", ::OpenApiPluginConfig) {
    application.openApiState().config = pluginConfig.build(OpenApiPluginData.DEFAULT, getRootPath(application))
    on(MonitoringEvent(ApplicationStarted)) { application ->
        try {
            OpenApiPlugin.generateOpenApiSpecs(application)
        } catch (e: Exception) {
            logger.error(e) { "Error during application startup in openapi-plugin" }
        }
    }
}

private fun getRootPath(application: Application): String? {
    if (application.rootPath.isNotBlank()) {
        return application.rootPath
    }
    return application.environment.config.propertyOrNull("ktor.deployment.rootPath")?.getString()
}


/**
 * Provides functionality to interact with OpenAPI specification generation.
 */
object OpenApiPlugin {

    /**
     * Generates new OpenAPI specification for the given application. Replaces previously generated specifications.
     */
    fun generateOpenApiSpecs(application: Application) {
        val state = application.openApiState()
        val routes = RouteCollector().collect({ application.plugin(RoutingRoot) }, state.config) + state.webhooks.map { (name, entry) ->
            RouteMeta(
                method = entry.first,
                path = name,
                documentation = entry.second.build(),
                protected = false,
                isWebhook = true
            )
        }
        val specs = OpenApiSpecBuilder().build(state.config, routes)
        state.openApiSpecs.clear()
        state.openApiSpecs.putAll(specs)
    }


    /**
     * Provides the generated specification with the given name. Throws if no specification with the given name exists (yet).
     * @param application the application the specification was generated for
     * @param name the name of the specification to get. [OpenApiPluginConfig.DEFAULT_SPEC_ID] if only one specification is used and
     * no name has been given
     * @return the OpenAPI specification with the given name as a string.
     */
    fun getOpenApiSpec(application: Application, name: String): String = application.openApiState().openApiSpecs[name]?.first
        ?: throw IllegalArgumentException("No OpenAPI documentation exists with name '$name'")


    /**
     * Provides the format of the generated specification with the given name. Throws if no specification with the given name exists (yet).
     * @param application the application the specification was generated for
     * @param name the name of the specification to get. [OpenApiPluginConfig.DEFAULT_SPEC_ID] if only one specification is used and
     * no ame has been given
     * @return the [OutputFormat] OpenAPI specification of the given name.
     */
    fun getOpenApiSpecFormat(application: Application, name: String): OutputFormat = application.openApiState().openApiSpecs[name]?.second
        ?: throw IllegalArgumentException("No OpenAPI documentation exists with name '$name'")

}


/**
 * Registers the route for serving an openapi-spec. When multiple specs are configured, the name of the one to serve has to be provided.
 * @param specName the name of the specification to get. [OpenApiPluginConfig.DEFAULT_SPEC_ID] if only one specification is used and
 * no name has been given
 */
fun Route.openApi(specName: String = OpenApiPluginConfig.DEFAULT_SPEC_ID) {
    route({ hidden = true }) {
        get {
            val application = call.application
            val contentType = when (OpenApiPlugin.getOpenApiSpecFormat(application, specName)) {
                OutputFormat.JSON -> ContentType.Application.Json
                OutputFormat.YAML -> ContentType.Text.Plain
            }
            call.respondText(contentType, HttpStatusCode.OK) { OpenApiPlugin.getOpenApiSpec(application, specName) }
        }
    }
}
