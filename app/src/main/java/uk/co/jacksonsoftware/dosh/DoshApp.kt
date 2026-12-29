package uk.co.jacksonsoftware.dosh

import android.app.Application
import android.content.Context

class DoshApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.start()
    }
}

val Context.appGraph: AppGraph get() = (applicationContext as DoshApp).graph
