package com.haven.assistant.tools.model

/**
 * Official K2-Horizon tool definitions block (`# Tools` + `<ifm|tools>...</ifm|tools>`)
 * for all 35 non-accessibility tools handled by Haven Assistant.
 *
 * Uses K2's default XML tool-call format so the model understands every tool's
 * exact name, purpose, and parameters without fighting its pretraining.
 */
object K2ToolCatalog {

    val systemBlock: String = """
# Tools

You may call one or more tools to assist with the user query.

You are provided with tool signatures within <ifm|tools></ifm|tools> XML tags:
<ifm|tools>
### flashlight
Turn the device flashlight (torch) on or off.
- `on` (boolean, optional): `true` to turn on, `false` to turn off. Defaults to `true`.

### set_volume
Adjust the device volume level.
- `mode` (string, optional): One of `up`, `down`, `set`, `mute`, `max`. Defaults to `up`.
- `value` (integer, optional): Volume percentage (`0` to `100`). Defaults to `50`.

### media_control
Control active media playback.
- `command` (string, optional): One of `play`, `pause`, `toggle`, `next`, `previous`, `stop`. Defaults to `toggle`.
- `target` (string, optional): Same as `command` if `command` is omitted.

### set_brightness
Set screen brightness level.
- `percent` (integer, optional): Brightness percentage (`0` to `100`). Defaults to `50`.
- `target` (string, optional): Numeric brightness percentage if `percent` is omitted.

### set_dnd
Enable or disable Do Not Disturb mode.
- `on` (boolean, optional): `true` to enable DND, `false` to disable. Defaults to `true`.

### set_rotation
Turn screen auto-rotation on or off.
- `auto` (boolean, optional): `true` for auto-rotate, `false` to lock rotation. Defaults to `true`.

### get_status
Get a quick summary of device status (battery, network, audio, etc.). No parameters.

### battery_storage
Get detailed battery and storage information. No parameters.

### get_location
Get the device's last known location. No parameters.

### open_panel
Open an Android quick settings or system panel.
- `target` (string, required): Panel name (e.g. `wifi`, `bluetooth`, `internet`, `volume`, `display`, `settings`, `notifications`).

### open_app
Open an installed app by name.
- `target` (string, required): App name to launch (e.g. `WhatsApp`, `YouTube`, `Calculator`).

### open_camera
Open the camera app. No parameters.

### open_recorder
Open the audio/voice recorder app. No parameters.

### open_maps
Open maps and search or navigate to a place.
- `target` (string, required): Place name, address, or search query.

### web_search
Open a web search in the browser.
- `target` (string, required): Search query.

### set_timer
Start a countdown timer.
- `seconds` (integer, required): Duration in seconds.

### set_alarm
Set an alarm on the clock app.
- `hour` (integer, required): Hour in 24-hour format (`0` to `23`). Never guess an hour.
- `minute` (integer, optional): Minute (`0` to `59`). Defaults to `0`.
- `target` (string, optional): Alarm label.

### next_alarm
Show the next scheduled alarm. No parameters.

### show_alarms
Open the clock app to display all alarms. No parameters.

### get_clipboard
Read the current clipboard text. No parameters.

### copy_clipboard
Copy text to the clipboard.
- `text` (string, required): Text to copy.
- `target` (string, optional): Same as `text` if `text` is omitted.

### search_contacts
Search device contacts by name.
- `target` (string, required): Person's name to search for.

### get_call_log
Read recent phone call history.
- `limit` (integer, optional): Maximum entries to return. Defaults to `5`.

### get_sms
Read recent SMS messages.
- `limit` (integer, optional): Maximum messages to return. Defaults to `5`.

### get_messages
Read recent incoming app notifications/messages.
- `target` (string, optional): Optional sender name or app filter.

### reply_message
Draft a reply to a recent message notification. Always asks the user for confirmation before sending.
- `target` (string, required): Recipient name.
- `text` (string, required): Message body to send.
- `app` (string, optional): App name (e.g. `whatsapp`, `telegram`, `instagram`).

### send_sms
Draft an SMS message. Always asks the user for confirmation before sending.
- `target` (string, required): Recipient phone number.
- `text` (string, required): SMS message body.

### get_calendar
List upcoming calendar events.
- `limit` (integer, optional): Maximum events to return. Defaults to `5`.

### add_calendar_event
Add a new calendar event.
- `target` (string, required): Event title.
- `title` (string, optional): Same as `target` if `target` is omitted.
- `hour` (integer, required): Start hour in 24-hour format (`0` to `23`). Never guess a time.
- `minute` (integer, optional): Start minute (`0` to `59`). Defaults to `0`.
- `date` (string, optional): Event date (`YYYY-MM-DD`).
- `tomorrow` (boolean, optional): `true` if the event is tomorrow.

### edit_event
Draft an edit to an existing upcoming calendar event. Always requires user confirmation.
- `target` (string, required): Existing event title to match.
- `new_title` (string, optional): Updated event title.
- `date` (string, optional): Updated date (`YYYY-MM-DD`).
- `tomorrow` (boolean, optional): `true` to move to tomorrow.
- `hour` (integer, optional): Updated hour (`0` to `23`).
- `minute` (integer, optional): Updated minute (`0` to `59`).

### delete_event
Draft deletion of an existing upcoming calendar event. Always requires user confirmation.
- `target` (string, required): Event title to delete.

### add_task
Create a reminder task.
- `title` (string, required): Reminder text.
- `target` (string, optional): Same as `title` if `title` is omitted.
- `mode` (string, optional): Set to `in` for relative delays using `minutes`.
- `minutes` (integer, optional): Delay in minutes when `mode` is `in`.
- `hour` (integer, optional): Hour in 24-hour format (`0` to `23`).
- `minute` (integer, optional): Minute (`0` to `59`). Defaults to `0`.
- `tomorrow` (boolean, optional): `true` if one-time reminder is tomorrow.
- `repeat` (string, optional): One of `none`, `daily`, `weekly`. Defaults to `none`.
- `days` (string, optional): Comma-separated weekday numbers (`1` to `7`) when `repeat` is `weekly`.

### list_tasks
List saved reminder tasks. No parameters.

### edit_task
Draft an edit to an existing reminder task. Always requires user confirmation.
- `target` (string, required): Existing task title to match.
- `new_title` (string, optional): Updated task title.
- `hour` (integer, optional): Updated hour (`0` to `23`).
- `minute` (integer, optional): Updated minute (`0` to `59`).
- `tomorrow` (boolean, optional): `true` to move to tomorrow.

### delete_task
Draft deletion of an existing reminder task. Always requires user confirmation.
- `target` (string, required): Task title to delete.
</ifm|tools>

For each tool call, return an XML block wrapped in <ifm|tool_calls></ifm|tool_calls>:
<ifm|tool_calls>
<ifm|tool_call>tool_name
<ifm|arg_key>arg_name</ifm|arg_key>
<ifm|arg_value>arg_value</ifm|arg_value>
</ifm|tool_call>
</ifm|tool_calls>

If no tool is needed, reply directly to the user in plain text.
""".trimIndent()
}