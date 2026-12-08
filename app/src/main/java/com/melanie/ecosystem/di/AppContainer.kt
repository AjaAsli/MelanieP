package com.melanie.ecosystem.di

import android.content.Context
import com.melanie.ecosystem.core.common.DeviceInfoProvider
import com.melanie.ecosystem.core.database.MelanieDatabase
import com.melanie.ecosystem.core.datastore.EcosystemPreferences
import com.melanie.ecosystem.core.network.EcosystemClient
import com.melanie.ecosystem.core.network.NsdDiscoveryManager
import com.melanie.ecosystem.core.security.CryptoManager
import com.melanie.ecosystem.data.EcosystemRepository
import com.melanie.ecosystem.feature.clipboard.ClipboardSyncManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val deviceInfoProvider = DeviceInfoProvider(appContext)
    val cryptoManager = CryptoManager()
    val preferences = EcosystemPreferences(appContext)
    val database = MelanieDatabase.getInstance(appContext)

    val pairedDeviceDao = database.pairedDeviceDao()
    val transferRecordDao = database.transferRecordDao()
    val activityEventDao = database.activityEventDao()

    val nsdDiscoveryManager = NsdDiscoveryManager(
        context = appContext,
        deviceInfoProvider = deviceInfoProvider,
        cryptoManager = cryptoManager,
        pairedDeviceDao = pairedDeviceDao
    )

    val client = EcosystemClient(
        context = appContext,
        deviceInfoProvider = deviceInfoProvider,
        cryptoManager = cryptoManager,
        preferences = preferences,
        pairedDeviceDao = pairedDeviceDao,
        transferRecordDao = transferRecordDao,
        activityEventDao = activityEventDao
    )

    val clipboardSyncManager = ClipboardSyncManager(
        context = appContext,
        cryptoManager = cryptoManager,
        preferences = preferences,
        pairedDeviceDao = pairedDeviceDao,
        activityEventDao = activityEventDao,
        client = client
    )

    val repository = EcosystemRepository(
        deviceInfoProvider = deviceInfoProvider,
        cryptoManager = cryptoManager,
        preferences = preferences,
        pairedDeviceDao = pairedDeviceDao,
        transferRecordDao = transferRecordDao,
        activityEventDao = activityEventDao,
        client = client
    )
}
