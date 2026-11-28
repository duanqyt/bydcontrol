package com.dphonor.roadbook.core.service

import com.dphonor.roadbook.core.error.AppError

enum class ServiceState { STOPPED, STARTING, RUNNING, DEGRADED, STOPPING }
enum class StartReason { USER, BOOT, WIDGET, AUTOMATION, TEST }

data class ServiceStatus(
    val state: ServiceState,
    val reason: StartReason? = null,
    val startedAt: Long = 0L,
    val lastError: AppError? = null,
)
