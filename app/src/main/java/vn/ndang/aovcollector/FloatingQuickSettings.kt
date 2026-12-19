package vn.ndang.aovcollector

import android.content.Context
import android.widget.LinearLayout

/**
 * "Cài đặt" in the box beside the floating panel ([SideSheet]): which Liên Quân, the way into the game, the photos of
 * that way, the touch marks; then pages of their own for the accounts, the step editor and the app. Never a
 * full-screen touch interceptor, and the panel stays where it is.
 */
internal object FloatingQuickSettings {
    const val TITLE = "Cài đặt"

    class Values(
        val variant: GameVariant,
        val smartLobby: Boolean,
        val traceEntry: Boolean,
        val gestureDebug: Boolean,
        val accounts: Int,
        /** False while a run goes or waits part way ([entryEditable]): the way into the game stays as it began. */
        val entryEditable: Boolean
    )

    interface Actions {
        /** False when the change is refused; the choice goes back. */
        fun variant(chosen: GameVariant): Boolean
        fun smartLobby(on: Boolean): Boolean
        fun traceEntry(on: Boolean)
        fun gestureDebug(on: Boolean)
        fun accounts()
        fun calibrate()
        fun openApp()
        fun closePanel()
    }

    fun page(context: Context, values: Values, actions: Actions): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(context)
        body.addView(Ui.section(context, "Bản game").apply { setPadding(0, Ui.dp(context, 2), 0, Ui.dp(context, 6)) })
        val builds = GameVariant.values().toList()
        var shown = builds.indexOf(values.variant)
        lateinit var group: android.widget.RadioGroup
        group = Ui.segmented(context, builds.map { if (it == GameVariant.TEST) "Thử nghiệm" else "Chính thức" }, shown) { i ->
            if (i == shown) return@segmented
            if (actions.variant(builds[i])) shown = i else group.post { Ui.segment(group, shown) }
        }
        for (i in 0 until group.childCount) {
            group.getChildAt(i).apply {
                isEnabled = values.entryEditable
                contentDescription = "Bản game: ${builds[i].label}"
            }
        }
        body.addView(group, LinearLayout.LayoutParams(-1, -2))
        body.addView(Ui.section(context, "Vào game"))
        lateinit var smart: android.widget.Switch
        smart = Ui.toggle(context, "Nhận diện sảnh", values.smartLobby) { on ->
            if (!actions.smartLobby(on)) smart.post { smart.isChecked = !on }
        }.apply {
            isEnabled = values.entryEditable
            contentDescription = "Nhận diện sảnh đang mở; vẫn kiểm tra UID đã cấu hình"
        }
        body.addView(smart, LinearLayout.LayoutParams(-1, -2))
        body.addView(Ui.toggle(context, "Lưu ảnh lúc vào game", values.traceEntry) { actions.traceEntry(it) }, LinearLayout.LayoutParams(-1, -2))
        body.addView(Ui.toggle(context, "Hiện điểm chạm", values.gestureDebug) { actions.gestureDebug(it) }, LinearLayout.LayoutParams(-1, -2))
        body.addView(Ui.divider(context).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(0, Ui.dp(context, 8), 0, Ui.dp(context, 4)) })
        body.addView(
            Ui.navRow(context, "Tài khoản", values.accounts.takeIf { it > 0 }?.toString(), R.drawable.ic_panel_account) { actions.accounts() }.apply {
                isEnabled = values.entryEditable
                alpha = if (values.entryEditable) 1f else .45f
                contentDescription = "Quản lý tài khoản"
            }
        )
        body.addView(Ui.navRow(context, "Chỉnh từng bước", icon = R.drawable.ic_panel_edit) { actions.calibrate() })
        body.addView(Ui.navRow(context, "Mở app", icon = R.drawable.ic_panel_home) { actions.openApp() })
        body.addView(Ui.navRow(context, "Đóng bảng nổi", icon = R.drawable.ic_panel_close) { actions.closePanel() })
        SideSheet.Page(TITLE, body)
    }

    /** Entry policy changes must never reinterpret a paused run or race an in-flight gesture/save. */
    fun entryEditable(working: Boolean, unfinishedRun: Boolean, teaching: Boolean, savingLibrary: Boolean) =
        !working && !unfinishedRun && !teaching && !savingLibrary
}
