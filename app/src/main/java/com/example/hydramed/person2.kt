package com.example.hydramed

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin


// ============================================================
// 1) البيانات: نوع التذكير + الكلاس + التخزين
// ============================================================
// التخزين هنا SharedPreferences + JSON — من غير Room ومن غير أي مكتبة،
// عشان يشتغل من غير أي تعديل في Gradle. لما مشروع الفريق يبقى فيه Room،
// بنستبدل كلاس ReminderDao ده بـ @Dao بنفس الدوال (observeAll / insert /
// setDone) وباقي الكود كله بيفضل زي ما هو.

object ReminderTypes {
    const val WATER = "WATER"
    const val MEDICATION = "MEDICATION"
}

object RepeatOptions {
    const val ONCE = "Once"
    const val DAILY = "Daily"
    const val EVERY_TWO_DAYS = "Every 2 days"
    const val WEEKLY = "Weekly"
    val all = listOf(ONCE, DAILY, EVERY_TWO_DAYS, WEEKLY)
}

data class Reminder(
    val id: Long = 0L,
    val type: String = ReminderTypes.WATER,
    val name: String = "",
    val hour: Int = 10,
    val minute: Int = 0,
    val repeat: String = RepeatOptions.DAILY,
    val notes: String = "",
    val done: Boolean = false
) {
    val formattedTime: String get() = formatTime(hour, minute)
    val isWater: Boolean get() = type == ReminderTypes.WATER
}

fun formatTime(hour: Int, minute: Int): String {
    val h = if (hour % 12 == 0) 12 else hour % 12
    val suffix = if (hour < 12) "AM" else "PM"
    return String.format(Locale.US, "%d:%02d %s", h, minute, suffix)
}

/** بديل الـ DAO. نفس الأسماء اللي هتكون في Room بعدين. */
class ReminderDao(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("hydramed", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(readFromDisk())

    /** نفس شكل Room: Flow بيتحدّث لوحده مع أي إضافة أو تعديل. */
    fun observeAll(): Flow<List<Reminder>> = state

    fun insert(reminder: Reminder): Long {
        val newId = if (reminder.id != 0L) {
            reminder.id
        } else {
            (state.value.maxOfOrNull { it.id } ?: 0L) + 1L
        }
        val list = state.value.toMutableList()
        list.add(reminder.copy(id = newId))
        writeToDisk(list)
        return newId
    }

    fun setDone(id: Long, done: Boolean) {
        writeToDisk(state.value.map { if (it.id == id) it.copy(done = done) else it })
    }

    private fun writeToDisk(list: List<Reminder>) {
        val sorted = list.sortedBy { it.hour * 60 + it.minute }
        state.value = sorted
        try {
            val array = JSONArray()
            sorted.forEach { r ->
                array.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("type", r.type)
                        .put("name", r.name)
                        .put("hour", r.hour)
                        .put("minute", r.minute)
                        .put("repeat", r.repeat)
                        .put("notes", r.notes)
                        .put("done", r.done)
                )
            }
            prefs.edit().putString(KEY, array.toString()).apply()
        } catch (e: Exception) {
            // لو الحفظ فشل بأي سبب، البيانات القديمة بتفضل زي ما هي
        }
    }

    private fun readFromDisk(): List<Reminder> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = mutableListOf<Reminder>()
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list.add(
                    Reminder(
                        id = o.optLong("id"),
                        type = o.optString("type", ReminderTypes.WATER),
                        name = o.optString("name", ""),
                        hour = o.optInt("hour", 10),
                        minute = o.optInt("minute", 0),
                        repeat = o.optString("repeat", RepeatOptions.DAILY),
                        notes = o.optString("notes", ""),
                        done = o.optBoolean("done", false)
                    )
                )
            }
            list.sortedBy { it.hour * 60 + it.minute }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private companion object {
        const val KEY = "reminders_json"
    }
}


// ============================================================
// 2) الـ ViewModel
// ============================================================

class RemindersViewModel(private val dao: ReminderDao) : ViewModel() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val remindersState = mutableStateOf<List<Reminder>>(emptyList())
    val reminders: List<Reminder> get() = remindersState.value

    init {
        scope.launch {
            dao.observeAll().collect { list -> remindersState.value = list }
        }
    }

    fun addWaterReminder(hour: Int, minute: Int, repeat: String) {
        scope.launch {
            dao.insert(
                Reminder(
                    type = ReminderTypes.WATER,
                    name = "Drink water",
                    hour = hour,
                    minute = minute,
                    repeat = repeat
                )
            )
        }
    }

    fun addMedicationReminder(name: String, hour: Int, minute: Int, repeat: String, notes: String) {
        scope.launch {
            dao.insert(
                Reminder(
                    type = ReminderTypes.MEDICATION,
                    name = name.trim().ifBlank { "Medication" },
                    hour = hour,
                    minute = minute,
                    repeat = repeat,
                    notes = notes.trim()
                )
            )
        }
    }

    fun toggleDone(reminder: Reminder) {
        scope.launch { dao.setDone(reminder.id, !reminder.done) }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val dao = ReminderDao(context)
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return RemindersViewModel(dao) as T
                }
            }
        }
    }
}


// ============================================================
// 3) الألوان (من التصميم)
// ============================================================

object HydraColors {
    val Primary = Color(0xFF3E80BA)
    val PrimaryLight = Color(0xFF6BA8DB)
    val ScreenBackground = Color(0xFFFFFFFF)
    val SegmentedTrack = Color(0xFFE7F0F7)
    val IconCircle = Color(0xFFE7F0F7)
    val CardBackground = Color(0xFFF4F7FA)
    val WaveLight = Color(0xFFDCEBF9)
    val WaveLighter = Color(0xFFEFF7FD)
    val FieldBorder = Color(0xFFE3E9EF)
    val Divider = Color(0xFFEDF1F5)
    val CheckRing = Color(0xFFC9D3DC)
    val TextPrimary = Color(0xFF1E2C3A)
    val TextSecondary = Color(0xFF7A8A99)
    val TextHint = Color(0xFFA9B6C2)
    val White = Color(0xFFFFFFFF)
}


// ============================================================
// 4) نص بسيط (من غير Material)
// ============================================================

@Composable
fun HydraText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: Int = 15,
    bold: Boolean = false,
    color: Color = HydraColors.TextPrimary,
    align: TextAlign = TextAlign.Start
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = fontSize.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = align
        )
    )
}


// ============================================================
// 5) الأيقونات (كلها Canvas — مفيش صور ولا مكتبة أيقونات)
// ============================================================

@Composable
fun DropIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.Primary,
    filled: Boolean = true,
    strokeWidth: Dp = 1.6.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val p = Path().apply {
            moveTo(0.5f * s, 0.05f * s)
            cubicTo(0.62f * s, 0.28f * s, 0.86f * s, 0.46f * s, 0.86f * s, 0.64f * s)
            cubicTo(0.86f * s, 0.84f * s, 0.70f * s, 0.96f * s, 0.5f * s, 0.96f * s)
            cubicTo(0.30f * s, 0.96f * s, 0.14f * s, 0.84f * s, 0.14f * s, 0.64f * s)
            cubicTo(0.14f * s, 0.46f * s, 0.38f * s, 0.28f * s, 0.5f * s, 0.05f * s)
            close()
        }
        if (filled) drawPath(p, tint) else drawPath(p, tint, style = Stroke(strokeWidth.toPx()))
    }
}

@Composable
fun PillIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.Primary,
    strokeWidth: Dp = 1.6.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        rotate(-45f) {
            val capW = 0.92f * s
            val capH = 0.44f * s
            val topLeft = Offset((size.width - capW) / 2f, (size.height - capH) / 2f)
            val radius = CornerRadius(capH / 2f, capH / 2f)
            drawRoundRect(tint, topLeft, Size(capW, capH), radius, style = Stroke(w))
            drawLine(
                tint,
                Offset(topLeft.x + capW / 2f, topLeft.y + w),
                Offset(topLeft.x + capW / 2f, topLeft.y + capH - w),
                w,
                StrokeCap.Round
            )
        }
    }
}

@Composable
fun ClockIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.TextPrimary,
    strokeWidth: Dp = 1.5.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(tint, 0.42f * s, c, style = Stroke(w))
        drawLine(tint, c, Offset(c.x, c.y - 0.20f * s), w, StrokeCap.Round)
        drawLine(tint, c, Offset(c.x + 0.15f * s, c.y), w, StrokeCap.Round)
    }
}

@Composable
fun RepeatIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.TextPrimary,
    strokeWidth: Dp = 1.5.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        val inset = 0.18f * s
        val arcSize = Size(s - inset * 2f, s - inset * 2f)
        drawArc(tint, 200f, 140f, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
        drawArc(tint, 20f, 140f, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
        val head = Path().apply {
            moveTo(0.20f * s, 0.30f * s)
            lineTo(0.10f * s, 0.36f * s)
            lineTo(0.24f * s, 0.42f * s)
            close()
        }
        drawPath(head, tint)
    }
}

@Composable
fun NotesIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.TextPrimary,
    strokeWidth: Dp = 1.5.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        drawRoundRect(
            tint,
            Offset(0.12f * s, 0.12f * s),
            Size(0.76f * s, 0.76f * s),
            CornerRadius(0.18f * s, 0.18f * s),
            style = Stroke(w)
        )
        drawLine(tint, Offset(0.30f * s, 0.40f * s), Offset(0.70f * s, 0.40f * s), w, StrokeCap.Round)
        drawLine(tint, Offset(0.30f * s, 0.58f * s), Offset(0.58f * s, 0.58f * s), w, StrokeCap.Round)
    }
}

@Composable
fun ChevronIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.TextHint,
    forward: Boolean = true,
    strokeWidth: Dp = 1.8.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val p = Path().apply {
            if (forward) {
                moveTo(0.36f * s, 0.18f * s)
                lineTo(0.64f * s, 0.50f * s)
                lineTo(0.36f * s, 0.82f * s)
            } else {
                moveTo(0.64f * s, 0.18f * s)
                lineTo(0.36f * s, 0.50f * s)
                lineTo(0.64f * s, 0.82f * s)
            }
        }
        drawPath(p, tint, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun CheckIcon(
    modifier: Modifier = Modifier,
    tint: Color = HydraColors.White,
    strokeWidth: Dp = 1.8.dp
) {
    Canvas(modifier) {
        val s = size.minDimension
        val p = Path().apply {
            moveTo(0.24f * s, 0.52f * s)
            lineTo(0.43f * s, 0.71f * s)
            lineTo(0.77f * s, 0.31f * s)
        }
        drawPath(p, tint, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun HomeIcon(modifier: Modifier = Modifier, tint: Color, strokeWidth: Dp = 1.6.dp) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        val roof = Path().apply {
            moveTo(0.10f * s, 0.48f * s)
            lineTo(0.50f * s, 0.12f * s)
            lineTo(0.90f * s, 0.48f * s)
        }
        drawPath(roof, tint, style = Stroke(w, cap = StrokeCap.Round))
        val body = Path().apply {
            moveTo(0.20f * s, 0.46f * s)
            lineTo(0.20f * s, 0.88f * s)
            lineTo(0.80f * s, 0.88f * s)
            lineTo(0.80f * s, 0.46f * s)
        }
        drawPath(body, tint, style = Stroke(w, cap = StrokeCap.Round))
    }
}

@Composable
fun BellIcon(modifier: Modifier = Modifier, tint: Color, strokeWidth: Dp = 1.6.dp) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        val bell = Path().apply {
            moveTo(0.22f * s, 0.70f * s)
            lineTo(0.22f * s, 0.46f * s)
            cubicTo(0.22f * s, 0.22f * s, 0.36f * s, 0.12f * s, 0.50f * s, 0.12f * s)
            cubicTo(0.64f * s, 0.12f * s, 0.78f * s, 0.22f * s, 0.78f * s, 0.46f * s)
            lineTo(0.78f * s, 0.70f * s)
            close()
        }
        drawPath(bell, tint)
        drawLine(tint, Offset(0.14f * s, 0.70f * s), Offset(0.86f * s, 0.70f * s), w, StrokeCap.Round)
        drawCircle(tint, 0.07f * s, Offset(0.50f * s, 0.84f * s))
    }
}

@Composable
fun BarsIcon(modifier: Modifier = Modifier, tint: Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val barW = 0.14f * s
        val gap = 0.11f * s
        val heights = listOf(0.34f, 0.62f, 0.86f)
        heights.forEachIndexed { index, h ->
            val left = 0.14f * s + index * (barW + gap)
            drawRoundRect(
                tint,
                Offset(left, 0.90f * s - h * s),
                Size(barW, h * s),
                CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
fun GearIcon(modifier: Modifier = Modifier, tint: Color, strokeWidth: Dp = 1.6.dp) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = strokeWidth.toPx()
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(tint, 0.26f * s, c, style = Stroke(w))
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45).toDouble())
            val r1 = 0.34f * s
            val r2 = 0.44f * s
            drawLine(
                tint,
                Offset(c.x + (r1 * cos(a)).toFloat(), c.y + (r1 * sin(a)).toFloat()),
                Offset(c.x + (r2 * cos(a)).toFloat(), c.y + (r2 * sin(a)).toFloat()),
                w,
                StrokeCap.Round
            )
        }
    }
}
// ============================================================
// 6) الرسومات: الكوباية + الكبسولة + الموجة
// ============================================================

@Composable
fun GlassIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = (s * 0.022f).coerceAtLeast(1.4.dp.toPx())
        val blue = HydraColors.Primary

        val water = Path().apply {
            moveTo(0.322f * s, 0.44f * s)
            cubicTo(0.40f * s, 0.415f * s, 0.45f * s, 0.465f * s, 0.50f * s, 0.44f * s)
            cubicTo(0.58f * s, 0.415f * s, 0.63f * s, 0.46f * s, 0.678f * s, 0.44f * s)
            lineTo(0.645f * s, 0.885f * s)
            cubicTo(0.60f * s, 0.925f * s, 0.40f * s, 0.925f * s, 0.355f * s, 0.885f * s)
            close()
        }
        drawPath(water, Color(0xFF8CC6EE))

        val body = Path().apply {
            moveTo(0.30f * s, 0.26f * s)
            lineTo(0.70f * s, 0.26f * s)
            lineTo(0.645f * s, 0.88f * s)
            cubicTo(0.60f * s, 0.94f * s, 0.40f * s, 0.94f * s, 0.355f * s, 0.88f * s)
            close()
        }
        drawPath(body, blue, style = Stroke(w))
        drawOval(
            blue,
            Offset(0.30f * s, 0.243f * s),
            Size(0.40f * s, 0.048f * s),
            style = Stroke(w * 0.85f)
        )
        drawLine(
            Color.White.copy(alpha = 0.9f),
            Offset(0.40f * s, 0.55f * s),
            Offset(0.40f * s, 0.70f * s),
            w * 1.8f,
            StrokeCap.Round
        )
        val dash = w * 1.5f
        drawLine(blue, Offset(0.16f * s, 0.30f * s), Offset(0.22f * s, 0.36f * s), dash, StrokeCap.Round)
        drawLine(blue, Offset(0.11f * s, 0.42f * s), Offset(0.19f * s, 0.44f * s), dash, StrokeCap.Round)
        drawLine(blue, Offset(0.84f * s, 0.30f * s), Offset(0.78f * s, 0.36f * s), dash, StrokeCap.Round)
        drawLine(blue, Offset(0.89f * s, 0.42f * s), Offset(0.81f * s, 0.44f * s), dash, StrokeCap.Round)
        drawLine(blue, Offset(0.44f * s, 0.14f * s), Offset(0.46f * s, 0.19f * s), dash, StrokeCap.Round)
        drawLine(blue, Offset(0.57f * s, 0.13f * s), Offset(0.55f * s, 0.18f * s), dash, StrokeCap.Round)
    }
}

@Composable
fun PillsIllustration(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val w = (s * 0.022f).coerceAtLeast(1.4.dp.toPx())
        val blue = HydraColors.Primary
        val light = Color(0xFFBFDDF5)
        val center = Offset(size.width / 2f, size.height / 2f)

        rotate(-38f, center) {
            val capW = 0.64f * s
            val capH = 0.29f * s
            val topLeft = Offset(center.x - capW / 2f - 0.03f * s, center.y - capH / 2f - 0.09f * s)
            val radius = CornerRadius(capH / 2f, capH / 2f)
            val capSize = Size(capW, capH)

            drawRoundRect(Color.White, topLeft, capSize, radius)
            clipPath(
                Path().apply {
                    addRect(Rect(topLeft.x + capW / 2f, topLeft.y, topLeft.x + capW, topLeft.y + capH))
                }
            ) {
                drawRoundRect(light, topLeft, capSize, radius)
            }
            drawRoundRect(blue, topLeft, capSize, radius, style = Stroke(w))
            drawLine(
                blue,
                Offset(topLeft.x + capW / 2f, topLeft.y + w),
                Offset(topLeft.x + capW / 2f, topLeft.y + capH - w),
                w,
                StrokeCap.Round
            )
        }

        val tablet = Offset(0.70f * s, 0.70f * s)
        drawCircle(light, 0.16f * s, tablet)
        drawCircle(blue, 0.16f * s, tablet, style = Stroke(w))
        drawLine(
            blue,
            Offset(tablet.x - 0.11f * s, tablet.y - 0.11f * s),
            Offset(tablet.x + 0.11f * s, tablet.y + 0.11f * s),
            w,
            StrokeCap.Round
        )
    }
}

@Composable
fun BottomWave(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val back = Path().apply {
            moveTo(0f, h * 0.42f)
            cubicTo(w * 0.22f, h * 0.12f, w * 0.44f, h * 0.78f, w * 0.66f, h * 0.50f)
            cubicTo(w * 0.80f, h * 0.32f, w * 0.92f, h * 0.56f, w, h * 0.40f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(back, HydraColors.WaveLight.copy(alpha = 0.75f))
        val front = Path().apply {
            moveTo(0f, h * 0.66f)
            cubicTo(w * 0.30f, h * 0.44f, w * 0.56f, h * 0.92f, w * 0.78f, h * 0.72f)
            cubicTo(w * 0.90f, h * 0.62f, w * 0.95f, h * 0.78f, w, h * 0.68f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(front, HydraColors.WaveLighter)
    }
}


// ============================================================
// 7) المكونات المشتركة
// ============================================================

@Composable
fun HydraScreen(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(Modifier.fillMaxSize().background(HydraColors.ScreenBackground)) {
        BottomWave(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(150.dp)
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp)) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    ChevronIcon(Modifier.size(20.dp), HydraColors.TextPrimary, forward = false)
                }
                HydraText(
                    text = title,
                    modifier = Modifier.align(Alignment.Center),
                    fontSize = 18,
                    bold = true,
                    align = TextAlign.Center
                )
            }
            content()
        }
    }
}

@Composable
fun FieldLabel(text: String, icon: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Spacer(Modifier.width(8.dp))
        HydraText(text = text, fontSize = 14, bold = true)
    }
}

@Composable
fun PickerField(text: String, onClick: () -> Unit, leading: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(HydraColors.White)
            .border(1.dp, HydraColors.FieldBorder, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        HydraText(text = text, modifier = Modifier.weight(1f), fontSize = 15, bold = true)
        ChevronIcon(Modifier.size(18.dp), HydraColors.TextHint)
    }
}

@Composable
fun InputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leading: @Composable () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(HydraColors.White)
            .border(1.dp, HydraColors.FieldBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                HydraText(text = placeholder, color = HydraColors.TextHint)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = HydraColors.TextPrimary, fontSize = 15.sp),
                cursorBrush = SolidColor(HydraColors.Primary),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(if (enabled) HydraColors.Primary else HydraColors.PrimaryLight)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        HydraText(text = text, fontSize = 16, bold = true, color = HydraColors.White)
    }
}

@Composable
fun RepeatDialog(selected: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(HydraColors.White)
                .padding(vertical = 12.dp)
        ) {
            HydraText(
                text = "Repeat",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                fontSize = 16,
                bold = true
            )
            RepeatOptions.all.forEach { option ->
                val isSelected = option == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(option) }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HydraText(
                        text = option,
                        modifier = Modifier.weight(1f),
                        color = if (isSelected) HydraColors.Primary else HydraColors.TextPrimary,
                        bold = isSelected
                    )
                    if (isSelected) {
                        CheckIcon(Modifier.size(18.dp), HydraColors.Primary)
                    }
                }
            }
        }
    }
}

@Composable
fun SegmentedTabs(selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(HydraColors.SegmentedTrack)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SegmentItem(
            text = "Water",
            selected = selected == ReminderTypes.WATER,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(ReminderTypes.WATER) }
        ) { tint ->
            DropIcon(Modifier.size(14.dp), tint)
        }
        SegmentItem(
            text = "Medication",
            selected = selected == ReminderTypes.MEDICATION,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(ReminderTypes.MEDICATION) }
        ) { tint ->
            PillIcon(Modifier.size(16.dp), tint, strokeWidth = 1.4.dp)
        }
    }
}

@Composable
fun SegmentItem(
    text: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val contentColor = if (selected) HydraColors.White else HydraColors.TextPrimary
    Row(
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(19.dp))
            .background(if (selected) HydraColors.Primary else Color.Transparent)
            .clickable { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon(contentColor)
        Spacer(Modifier.width(8.dp))
        HydraText(text = text, fontSize = 14, color = contentColor)
    }
}

@Composable
fun ReminderRow(reminder: Reminder, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable { onToggle() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(HydraColors.IconCircle),
            contentAlignment = Alignment.Center
        ) {
            if (reminder.isWater) {
                DropIcon(Modifier.size(20.dp))
            } else {
                PillIcon(Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            HydraText(text = reminder.name, fontSize = 15, bold = true)
            Spacer(Modifier.height(2.dp))
            HydraText(text = reminder.formattedTime, fontSize = 13, color = HydraColors.TextSecondary)
        }
        if (reminder.done) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(HydraColors.Primary),
                contentAlignment = Alignment.Center
            ) {
                CheckIcon(Modifier.size(14.dp))
            }
        } else {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .border(1.6.dp, HydraColors.CheckRing, CircleShape)
            )
        }
    }
}


// ============================================================
// 8) الشاشات التلاتة
// ============================================================

@Composable
fun AddWaterReminderScreen(
    viewModel: RemindersViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var hour by remember { mutableStateOf(10) }
    var minute by remember { mutableStateOf(0) }
    var repeat by remember { mutableStateOf(RepeatOptions.DAILY) }
    var showRepeat by remember { mutableStateOf(false) }

    val timePicker = remember {
        TimePickerDialog(
            context,
            { _, h, m ->
                hour = h
                minute = m
            },
            hour,
            minute,
            false
        )
    }

    HydraScreen(title = "Add Water Reminder", onBack = onBack) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GlassIllustration(Modifier.size(132.dp))
            }
            Spacer(Modifier.height(32.dp))

            FieldLabel(text = "Reminder time") {
                ClockIcon(Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            PickerField(
                text = formatTime(hour, minute),
                onClick = {
                    timePicker.updateTime(hour, minute)
                    timePicker.show()
                },
                leading = { ClockIcon(Modifier.size(20.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(20.dp))

            FieldLabel(text = "Repeat") {
                RepeatIcon(Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            PickerField(
                text = repeat,
                onClick = { showRepeat = true },
                leading = { RepeatIcon(Modifier.size(18.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(24.dp))
        }

        Box(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
            PrimaryButton(
                text = "Save",
                onClick = {
                    viewModel.addWaterReminder(hour, minute, repeat)
                    onSaved()
                }
            )
        }
    }

    if (showRepeat) {
        RepeatDialog(
            selected = repeat,
            onSelect = {
                repeat = it
                showRepeat = false
            },
            onDismiss = { showRepeat = false }
        )
    }
}

@Composable
fun AddMedicationReminderScreen(
    viewModel: RemindersViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var hour by remember { mutableStateOf(10) }
    var minute by remember { mutableStateOf(0) }
    var repeat by remember { mutableStateOf(RepeatOptions.DAILY) }
    var notes by remember { mutableStateOf("") }
    var showRepeat by remember { mutableStateOf(false) }

    val timePicker = remember {
        TimePickerDialog(
            context,
            { _, h, m ->
                hour = h
                minute = m
            },
            hour,
            minute,
            false
        )
    }

    HydraScreen(title = "Add Medication Reminder", onBack = onBack) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                PillsIllustration(Modifier.size(124.dp))
            }
            Spacer(Modifier.height(28.dp))

            FieldLabel(text = "Medication name") {
                PillIcon(Modifier.size(18.dp))
            }
            Spacer(Modifier.height(10.dp))
            InputField(
                value = name,
                onValueChange = { name = it },
                placeholder = "e.g. Ferrodunal",
                leading = { PillIcon(Modifier.size(18.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(18.dp))

            FieldLabel(text = "Reminder time") {
                ClockIcon(Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            PickerField(
                text = formatTime(hour, minute),
                onClick = {
                    timePicker.updateTime(hour, minute)
                    timePicker.show()
                },
                leading = { ClockIcon(Modifier.size(20.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(18.dp))

            FieldLabel(text = "Repeat") {
                RepeatIcon(Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            PickerField(
                text = repeat,
                onClick = { showRepeat = true },
                leading = { RepeatIcon(Modifier.size(18.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(18.dp))

            FieldLabel(text = "Notes (optional)") {
                NotesIcon(Modifier.size(18.dp))
            }
            Spacer(Modifier.height(10.dp))
            InputField(
                value = notes,
                onValueChange = { notes = it },
                placeholder = "e.g. After meal",
                leading = { NotesIcon(Modifier.size(18.dp), HydraColors.TextSecondary) }
            )

            Spacer(Modifier.height(24.dp))
        }

        Box(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
            PrimaryButton(
                text = "Save",
                enabled = name.isNotBlank(),
                onClick = {
                    viewModel.addMedicationReminder(name, hour, minute, repeat, notes)
                    onSaved()
                }
            )
        }
    }

    if (showRepeat) {
        RepeatDialog(
            selected = repeat,
            onSelect = {
                repeat = it
                showRepeat = false
            },
            onDismiss = { showRepeat = false }
        )
    }
}

@Composable
fun RemindersScreen(viewModel: RemindersViewModel) {
    var tab by remember { mutableStateOf(ReminderTypes.WATER) }
    val shown = viewModel.reminders.filter { it.type == tab }

    Box(Modifier.fillMaxSize().background(HydraColors.ScreenBackground)) {
        BottomWave(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(120.dp)
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(16.dp))
            HydraText(text = "Reminders", fontSize = 26, bold = true)
            Spacer(Modifier.height(16.dp))
            SegmentedTabs(selected = tab, onSelect = { tab = it })
            Spacer(Modifier.height(22.dp))
            HydraText(text = "Today", fontSize = 17, bold = true)
            Spacer(Modifier.height(12.dp))

            if (shown.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    DropIcon(Modifier.size(34.dp))
                    Spacer(Modifier.height(12.dp))
                    HydraText(
                        text = if (tab == ReminderTypes.WATER) {
                            "No water reminders yet"
                        } else {
                            "No medication reminders yet"
                        },
                        fontSize = 15,
                        bold = true
                    )
                    Spacer(Modifier.height(6.dp))
                    HydraText(
                        text = "Add one from the Home screen.",
                        fontSize = 13,
                        color = HydraColors.TextSecondary
                    )
                }
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(HydraColors.CardBackground)
                ) {
                    items(shown, key = { it.id }) { reminder ->
                        ReminderRow(
                            reminder = reminder,
                            onToggle = { viewModel.toggleDone(reminder) }
                        )
                        if (reminder != shown.last()) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 70.dp)
                                    .height(1.dp)
                                    .background(HydraColors.Divider)
                            )
                        }
                    }
                }
            }
        }
    }
}


// ============================================================
// 9) Person2App — البداية بتاعة شاشاتك
// ============================================================

@Composable
fun Person2App(viewModel: RemindersViewModel) {
    var route by remember { mutableStateOf("home") }
    var tab by remember { mutableStateOf("home") }

    when (route) {
        "add_water" -> AddWaterReminderScreen(
            viewModel = viewModel,
            onBack = { route = "home" },
            onSaved = {
                tab = "reminders"
                route = "home"
            }
        )

        "add_medication" -> AddMedicationReminderScreen(
            viewModel = viewModel,
            onBack = { route = "home" },
            onSaved = {
                tab = "reminders"
                route = "home"
            }
        )

        else -> Column(Modifier.fillMaxSize().background(HydraColors.ScreenBackground)) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    "home" -> Person2Home(
                        viewModel = viewModel,
                        onAddWater = { route = "add_water" },
                        onAddMedication = { route = "add_medication" }
                    )

                    "reminders" -> RemindersScreen(viewModel)

                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        HydraText(
                            text = "Stats / Settings (Person 3)",
                            fontSize = 14,
                            color = HydraColors.TextSecondary
                        )
                    }
                }
            }
            Person2BottomBar(selected = tab, onSelect = { tab = it })
        }
    }
}

@Composable
fun Person2Home(
    viewModel: RemindersViewModel,
    onAddWater: () -> Unit,
    onAddMedication: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        BottomWave(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(140.dp)
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(24.dp))
            HydraText(text = "HydraMed", fontSize = 26, bold = true)
            Spacer(Modifier.height(6.dp))
            HydraText(
                text = viewModel.reminders.count { it.isWater }.toString() + " water • " +
                        viewModel.reminders.count { !it.isWater }.toString() + " medication",
                fontSize = 13,
                color = HydraColors.TextSecondary
            )
            Spacer(Modifier.height(28.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(HydraColors.CardBackground)
                    .clickable { onAddWater() }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIllustration(Modifier.size(44.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    HydraText(text = "Add Water Reminder", fontSize = 15, bold = true)
                    Spacer(Modifier.height(2.dp))
                    HydraText(
                        text = "Every glass, on time",
                        fontSize = 12,
                        color = HydraColors.TextSecondary
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(HydraColors.CardBackground)
                    .clickable { onAddMedication() }
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillsIllustration(Modifier.size(44.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    HydraText(text = "Add Medication Reminder", fontSize = 15, bold = true)
                    Spacer(Modifier.height(2.dp))
                    HydraText(
                        text = "Never miss a dose",
                        fontSize = 12,
                        color = HydraColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun Person2BottomBar(selected: String, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().background(HydraColors.White)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(HydraColors.Divider))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(64.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomItem("home", "Home", selected, onSelect) { tint ->
                HomeIcon(Modifier.size(22.dp), tint)
            }
            BottomItem("reminders", "Reminders", selected, onSelect) { tint ->
                BellIcon(Modifier.size(22.dp), tint)
            }
            BottomItem("stats", "Stats", selected, onSelect) { tint ->
                BarsIcon(Modifier.size(22.dp), tint)
            }
            BottomItem("settings", "Settings", selected, onSelect) { tint ->
                GearIcon(Modifier.size(22.dp), tint)
            }
        }
    }
}

@Composable
fun BottomItem(
    key: String,
    label: String,
    selected: String,
    onSelect: (String) -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val tint = if (selected == key) HydraColors.Primary else HydraColors.TextSecondary
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable { onSelect(key) }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        icon(tint)
        Spacer(Modifier.height(3.dp))
        HydraText(text = label, fontSize = 10, color = tint)
    }
}
