package io.github.ezn24.droidcar.ui

import android.app.Activity
import androidx.appcompat.app.AlertDialog

/**
 * Message dialog: title + body (scrollable when long) + action buttons, drawn with Compose ([ComposeDialogs]): the
 * Morphe-style sheet on the phone, an iOS-style alert on a car display. The API stayed so no call site changed.
 *
 * Not a bare `AlertDialog.Builder.setMessage`: the system dialog under `Theme.AppCompat.DayNight` follows neither
 * design. Layout: on the phone 1-2 actions sit in a row aligned right and 3 or more stack at full width; on the car
 * two actions sit side by side and any other count stacks, as iOS alerts do.
 */
object DarkMessageDialog {
    enum class Emphasis {
        /** Solid emphasis button (bg_cta_fill). */
        PRIMARY,

        /** Text button (bg_tbtn). */
        TEXT,

        /** Dangerous action (dark red background). */
        DANGER,
    }

    /**
     * @param dismissOnClick whether to dismiss automatically after a click (default true). Pass false when the dialog
     *        must stay (e.g. let the user retry after a validation failure).
     */
    data class Action(
        val label: String,
        val emphasis: Emphasis = Emphasis.TEXT,
        val dismissOnClick: Boolean = true,
        val onClick: () -> Unit,
    )

    /**
     * @param actions in display order; right-aligned in a row, top to bottom when stacked
     * @param cancelable whether back key / outside tap can dismiss
     * @param onCancel callback when dismissed by cancelling (null = don't care)
     */
    fun show(
        activity: Activity,
        title: String,
        message: String,
        actions: List<Action>,
        cancelable: Boolean = true,
        onCancel: (() -> Unit)? = null,
        /** Optional input under the message (e.g. a PIN field). */
        extra: android.view.View? = null,
    ): AlertDialog {
        val car = ComposeDialogs.onCar(activity)
        val night = ComposeDialogs.isNight(activity)
        return ComposeDialogs.show(activity, cancelable, onCancel) { dismiss ->
            // Debounce: the callback usually navigates / reopens a flow / writes system settings
            val once = rememberOnce()
            val buttons =
                actions.map { action ->
                    ComposeDialogs.Button(
                        label = action.label,
                        primary = action.emphasis == Emphasis.PRIMARY,
                        danger = action.emphasis == Emphasis.DANGER,
                    ) {
                        if (action.dismissOnClick) {
                            once {
                                action.onClick()
                                dismiss()
                            }
                        } else {
                            action.onClick()
                        }
                    }
                }
            if (car) {
                ComposeDialogs.CarAlert(title, message, buttons, extra, night)
            } else {
                ComposeDialogs.PhoneMessage(title, message, buttons, extra)
            }
        }
    }
}
