package com.razor.drive.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import com.razor.drive.R

/** Milestone 1 placeholder screen for Android Auto. */
class RazorDriveCarScreen(carContext: CarContext) : Screen(carContext) {

    override fun onGetTemplate(): Template =
        MessageTemplate.Builder(carContext.getString(R.string.auto_placeholder_body))
            .setHeader(
                Header.Builder()
                    .setTitle(carContext.getString(R.string.app_name))
                    .build(),
            )
            .build()
}
