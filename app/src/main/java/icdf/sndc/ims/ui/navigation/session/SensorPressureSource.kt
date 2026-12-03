package icdf.sndc.ims.ui.navigation.session

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 手機氣壓計（Sensor.TYPE_PRESSURE）的 [PressureSource]，以簡單低通濾波去除雜訊。
 *
 * 預留給正式版（定位模組整合時使用）；目前 debug 版用 [SimulatedPressureSource]。
 * 沒有氣壓計的手機 [available] 為 false，讀數一直是 null（此時不會換樓層）。
 */
class SensorPressureSource(context: Context, private val smoothing: Float = 0.2f) : PressureSource, SensorEventListener {
    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
    private val _pressure = MutableStateFlow<Float?>(null)
    override val pressureHpa: StateFlow<Float?> = _pressure.asStateFlow()

    val available: Boolean get() = sensor != null

    fun start() {
        sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val raw = event.values.firstOrNull() ?: return
        val prev = _pressure.value
        _pressure.value = if (prev == null) raw else prev + smoothing * (raw - prev)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
