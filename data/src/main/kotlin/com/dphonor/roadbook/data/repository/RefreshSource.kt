package com.dphonor.roadbook.data.repository

import com.dphonor.roadbook.core.model.VehiclePatch

/**
 * Pulls a sparse vehicle patch when the repository is refreshed.
 *
 * The data module deliberately ships [NoOpRefreshSource] as the default so the repository
 * never opens a network connection or invents cloud behaviour on its own.
 */
fun interface RefreshSource {
    suspend fun refresh(force: Boolean): VehiclePatch?
}

/** Default source: [DefaultVehicleRepository.refresh] only re-evaluates freshness. */
object NoOpRefreshSource : RefreshSource {
    override suspend fun refresh(force: Boolean): VehiclePatch? = null
}
