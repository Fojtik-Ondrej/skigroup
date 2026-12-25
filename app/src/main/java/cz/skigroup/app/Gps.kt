package cz.skigroup.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority

fun gpsOn(c: Context) = LocationManagerCompat.isLocationEnabled(c.getSystemService(Context.LOCATION_SERVICE) as LocationManager)

/** Vrátí funkci, která akci provede až se zapnutou polohou; jinak nabídne systémové okno na zapnutí. */
@Composable
fun rememberWithGps(refused: () -> Unit): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) pending?.invoke() else refused()
        pending = null
    }
    return { action ->
        val request = LocationSettingsRequest.Builder()
            .addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).build())
            .setAlwaysShow(true).build()
        LocationServices.getSettingsClient(context).checkLocationSettings(request)
            .addOnSuccessListener { action() }
            .addOnFailureListener { e ->
                if (e is ResolvableApiException) {
                    pending = action
                    launcher.launch(IntentSenderRequest.Builder(e.resolution).build())
                } else if (gpsOn(context)) action()
                else {
                    refused()
                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
            }
    }
}
