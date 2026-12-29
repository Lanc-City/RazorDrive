package com.razor.drive.auto

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session

/** One Android Auto connection. Creates the car screen when the host connects. */
class RazorDriveCarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen = RazorDriveCarScreen(carContext)
}
