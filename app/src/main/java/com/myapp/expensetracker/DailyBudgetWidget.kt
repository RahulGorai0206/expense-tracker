package com.myapp.expensetracker

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.myapp.expensetracker.worker.WidgetMidnightWorker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/** Today's spending allowance, and how much of it is left. */
class DailyBudgetWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val db = AppDatabase.getDatabase(context)
        val now = System.currentTimeMillis()
        val monthKey = SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(Date(now))
        val budget = db.monthlyBudgetDao().getEffectiveBudget(monthKey)?.amount ?: 0.0
        val day = DailyBudget.dayAt(now)

        // The query includes both ends, so each range stops just short of the next.
        suspend fun spent(from: Long, until: Long) =
            db.transactionDao().getTotalSpentBetween(from, until - 1) ?: 0.0

        val today = DailyBudget(
            budget = budget,
            spentBeforeToday = spent(day.monthStart, day.start),
            spentToday = spent(day.start, day.end),
            daysLeft = day.daysLeft
        )

        provideContent {
            GlanceTheme { Content(today) }
        }
    }

    @Composable
    private fun Content(today: DailyBudget) {
        val context = LocalContext.current
        val isShort = LocalSize.current.height < 100.dp
        val hasBudget = today.budget > 0
        val isOver = today.remainingToday.roundToLong() < 0

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.surface)
                .clickable(
                    actionStartActivity(
                        Intent().setComponent(ComponentName(context, MainActivity::class.java))
                    )
                )
                .padding(horizontal = 12.dp, vertical = if (isShort) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Daily budget",
                style = TextStyle(
                    fontSize = if (isShort) 11.sp else 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = GlanceTheme.colors.primary
                ),
                maxLines = 1
            )
            Text(
                text = if (hasBudget) rupees(today.allowedToday) else "Not set",
                style = TextStyle(
                    fontSize = if (isShort) 20.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = GlanceTheme.colors.onSurface
                ),
                modifier = GlanceModifier.padding(bottom = if (isShort) 0.dp else 2.dp),
                maxLines = 1
            )
            Text(
                text = when {
                    !hasBudget -> "Set a monthly budget"
                    isOver -> "Over today by"
                    else -> "Left today"
                },
                style = TextStyle(
                    fontSize = if (isShort) 10.sp else 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = GlanceTheme.colors.onSurfaceVariant
                ),
                modifier = GlanceModifier.padding(bottom = if (isShort) 0.dp else 2.dp),
                maxLines = 1
            )
            if (hasBudget) {
                Box(
                    modifier = GlanceModifier
                        .background(
                            if (isOver) {
                                GlanceTheme.colors.errorContainer
                            } else {
                                GlanceTheme.colors.secondaryContainer
                            }
                        )
                        .cornerRadius(8.dp)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = rupees(kotlin.math.abs(today.remainingToday)),
                        style = TextStyle(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isOver) {
                                GlanceTheme.colors.onErrorContainer
                            } else {
                                GlanceTheme.colors.onSecondaryContainer
                            }
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }

    private fun rupees(amount: Double): String = "₹${"%,d".format(amount.roundToLong())}"
}

class DailyBudgetWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DailyBudgetWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetMidnightWorker.schedule(context)
    }
}
