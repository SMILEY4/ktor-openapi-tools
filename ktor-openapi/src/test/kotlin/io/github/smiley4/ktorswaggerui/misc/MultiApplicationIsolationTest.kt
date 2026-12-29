package io.github.smiley4.ktorswaggerui.misc

import io.github.smiley4.ktoropenapi.OpenApi
import io.github.smiley4.ktoropenapi.get
import io.github.smiley4.ktoropenapi.openApi
import io.github.smiley4.ktoropenapi.webhook
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.testing.testApplication
import kotlin.test.Test

/**
 * The "OpenApi" plugin used to keep its generated specs, config and registered webhooks in top-level/object-level
 * global state, shared by every [io.ktor.server.application.Application] running in the same JVM. This meant that
 * webhooks (and, if config were ever read lazily, plugin configuration) registered in one application could leak
 * into the generated spec of a completely unrelated application. This test locks down that each application's
 * state is properly isolated.
 */
class MultiApplicationIsolationTest {

    @Test
    fun `webhooks registered in one application do not leak into another application's spec`() {
        // "Application A" registers a webhook - its own spec must contain it.
        testApplication {
            val client = createClient {}
            install(OpenApi)
            routing {
                route("api.json") { openApi() }
                webhook(HttpMethod.Post, "appA-webhook") { description = "from app A" }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldContain "appA-webhook"
        }

        // "Application B" is a separate, unrelated application (simulating a second Application instance
        // running in the same JVM, e.g. a second test or a second embedded server) that never registered
        // any webhook. Its spec must not know about app A's webhook.
        testApplication {
            val client = createClient {}
            install(OpenApi)
            routing {
                route("api.json") { openApi() }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldNotContain "appA-webhook"
        }
    }


    @Test
    fun `each application only ever sees its own webhooks`() {
        testApplication {
            val client = createClient {}
            install(OpenApi)
            routing {
                route("api.json") { openApi() }
                webhook(HttpMethod.Post, "webhookOne") { description = "first" }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldContain "webhookOne"
        }

        testApplication {
            val client = createClient {}
            install(OpenApi)
            routing {
                route("api.json") { openApi() }
                webhook(HttpMethod.Post, "webhookTwo") { description = "second" }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldContain "webhookTwo"
            body shouldNotContain "webhookOne"
        }
    }


    @Test
    fun `plugin configuration of one application does not leak into another application's spec`() {
        testApplication {
            val client = createClient {}
            install(OpenApi) {
                info { title = "Application A Title" }
            }
            routing {
                route("api.json") { openApi() }
                get("hello") { call.respondText("Hello") }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldContain "\"title\" : \"Application A Title\""
        }

        testApplication {
            val client = createClient {}
            install(OpenApi) {
                info { title = "Application B Title" }
            }
            routing {
                route("api.json") { openApi() }
                get("hello") { call.respondText("Hello") }
            }
            val body = client.get("api.json").bodyAsText()
            body shouldContain "\"title\" : \"Application B Title\""
            body shouldNotContain "Application A Title"
        }
    }

}
