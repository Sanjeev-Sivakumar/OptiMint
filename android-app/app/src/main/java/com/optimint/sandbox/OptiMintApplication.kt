package com.optimint.sandbox

import android.app.Application
import com.optimint.sandbox.crypto.TeeKeystoreVault
import com.optimint.sandbox.data.OptiMintDatabase
import com.optimint.sandbox.sync.ConnectivityObserver
import com.optimint.sandbox.watch.WatchNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class OptiMintApplication : Application() {

    lateinit var database: OptiMintDatabase
        private set

    lateinit var connectivityObserver: ConnectivityObserver
        private set

    override fun onCreate() {
        super.onCreate()
        database = OptiMintDatabase.getInstance(this)
        connectivityObserver = ConnectivityObserver(this).apply { register() }
        WatchNotificationHelper.ensureChannel(this)
        CoroutineScope(Dispatchers.IO).launch {
            TeeKeystoreVault.ensureHolderKeyPair()
        }
    }
}
