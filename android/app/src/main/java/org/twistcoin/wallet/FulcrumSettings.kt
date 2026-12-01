package org.twistcoin.wallet
import android.content.Context

internal class FulcrumSettings(context: Context) {
    private val preferences=context.getSharedPreferences("fulcrum-server",Context.MODE_PRIVATE)
    fun read(): FulcrumEndpoint? {
        val host=preferences.getString("host",null) ?: return null
        return FulcrumEndpoint(host,preferences.getInt("port",50002))
    }
    fun save(endpoint: FulcrumEndpoint) {
        check(preferences.edit().putString("host",endpoint.host).putInt("port",endpoint.port).commit()) { "Could not save server settings" }
    }
    fun usePublicNodes() {
        check(preferences.edit().remove("host").remove("port").commit()) { "Could not save connection settings" }
    }
}
