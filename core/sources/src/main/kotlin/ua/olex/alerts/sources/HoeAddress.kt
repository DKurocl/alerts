package ua.olex.alerts.sources

import okhttp3.HttpUrl.Companion.toHttpUrl
import ua.olex.alerts.model.QueueId

/** What the operator answers for one building: its hourly-outage subqueues, usually one and sometimes several. */
data class AddressQueues(val queues: List<QueueId>)

/**
 * The operator's public "queue by address" form: settlement, street, house, then the subqueues. The same requests its own page
 * sends; only what the owner typed is sent, and nothing is stored on the way.
 */
class HoeAddressSource {
    private val http = SourceHttp()

    fun settlements(term: String): List<AddressOption> = options("settlements", null, term)

    fun streets(settlementId: String, term: String): List<AddressOption> = options("streets", settlementId, term)

    fun houses(streetId: String): List<String> = HoeAddressParser.parseHouses(http.get("$BASE/houses/$streetId".toHttpUrl().toString(), ajax = true).body)

    fun queues(streetId: String, house: String): AddressQueues =
        HoeAddressParser.parseQueues(http.postForm("$BASE/shutdown-queues", mapOf("streetId" to streetId, "house" to house)).body)

    private fun options(kind: String, parent: String?, term: String): List<AddressOption> {
        val url = BASE.toHttpUrl().newBuilder().addPathSegment(kind).apply { parent?.let(::addPathSegment) }
            .addQueryParameter("term", term.trim()).build()
        return HoeAddressParser.parseOptions(http.get(url.toString(), ajax = true).body)
    }

    private companion object { const val BASE = "https://hoe.com.ua" }
}
