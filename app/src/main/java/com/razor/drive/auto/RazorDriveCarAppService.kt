package com.razor.drive.auto

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator

/**
 * Android Auto entry point. The car host binds to this service when the phone is connected to a car display.
 *
 * Milestone 1 provides the service and a placeholder screen so the `auto` module compiles and is wired
 * into the manifest. The map and navigation experience for cars arrives in a later milestone.
 */
class RazorDriveCarAppService : CarAppService() {

    // Development setting for Milestone 1. Restrict allowed hosts before a public release.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(sessionInfo: SessionInfo): Session = RazorDriveCarSession()
}
