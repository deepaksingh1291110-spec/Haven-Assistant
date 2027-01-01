package com.haven.assistant.tools.model

/**
 * Official K2-Horizon tool definitions block (`# Tools` + `<ifm|tools>...</ifm|tools>`)
 * for all 35 non-accessibility tools handled by Haven Assistant.
 *
 * Uses K2's official markdown tool presentation and XML tool-call format.
 */
object K2ToolCatalog {

    val systemBlock: String = """
# Tools

You may call one or more tools to assist with the user query.

Available tools are:
<ifm|tools>
## flashlight
Turn the device flashlight (torch) on or off.

**Parameters**
- `on` *(boolean)* - `true` to turn on, `false` to turn off. Defaults to `true`.

## set_volume
Adjust the device volume level.

**Parameters**
- `mode` *(string)* - One of `up`, `down`, `set`, `mute`, `max`. Defaults to `up`.
- `value` *(integer)* - Volume percentage (`0` to `100`). Defaults to `50`.

## media_control
Control active media playback.

**Parameters**
- `command` *(string)* - One of `play`, `pause`, `toggle`, `next`, `previous`, `stop`. Defaults to `toggle`.
- `target` *(string)* - Same as `command` if `command` is omitted.

## set_brightness
Set screen brightness level.

**Parameters**
- `percent` *(integer)* - Brightness percentage (`0` to `100`). Defaults to `50`.
- `target` *(string)* - Numeric brightness percentage if `percent` is omitted.

## set_dnd
Enable or disable Do Not Disturb mode.

**Parameters**
- `on` *(boolean)* - `true` to enable DND, `false` to disable. Defaults to `true`.

## set_rotation
Turn screen auto-rotation on or off.

**Parameters**
- `auto` *(boolean)* - `true` for auto-rotate, `false` to lock rotation. Defaults to `true`.

## get_status
Get a quick summary of device status (battery, network, audio, etc.).

**Parameters**
- None

## battery_storage
Get detailed battery and storage information.

**Parameters**
- None

## get_location
Get the device's last known location.

**Parameters**
- None

## open_panel
Open an Android quick settings or system panel.

**Parameters**
- `target` *(string, required)* - Panel name (e.g. `wifi`, `bluetooth`, `internet`, `volume`, `display`, `settings`, `notifications`).

## open_app
Open an installed app by name.

**Parameters**
- `target` *(string, required)* - App name to launch (e.g. `WhatsApp`, `YouTube`, `Calculator`).

## open_camera
Open the camera app.

**Parameters**
- None

## open_recorder
Open the audio/voice recorder app.

**Parameters**
- None

## open_maps
Open maps and search or navigate to a place.

**Parameters**
- `target` *(string, required)* - Place name, address, or search query.

## web_search
Open a web search in the browser.

**Parameters**
- `target` *(string, required)* - Search query.

## set_timer
Start a countdown timer.

**Parameters**
- `seconds` *(integer, required)* - Duration in seconds.

## set_alarm
Set an alarm on the clock app.

**Parameters**
- `hour` *(integer, required)* - Hour in 24-hour format (`0` to `23`). Never guess an hour.
- `minute` *(integer)* - Minute (`0` to `59`). Defaults to `0`.
- `target` *(string)* - Alarm label.

## next_alarm
Show the next scheduled alarm.

**Parameters**
- None

## show_alarms
Open the clock app to display all alarms.

**Parameters**
- None

## get_clipboard
Read the current clipboard text.

**Parameters**
- None

## copy_clipboard
Copy text to the clipboard.

**Parameters**
- `text` *(string, required)* - Text to copy.
- `target` *(string)* - Same as `text` if `text` is omitted.

## search_contacts
Search device contacts by name.

**Parameters**
- `target` *(string, required)* - Person's name to search for.

## get_call_log
Read recent phone call history.

**Parameters**
- `limit` *(integer)* - Maximum entries to return. Defaults to `5`.

## get_sms
Read recent SMS messages.

**Parameters**
- `limit` *(integer)* - Maximum messages to return. Defaults to `5`.

## get_messages
Read recent incoming app notifications/messages.

**Parameters**
- `target` *(string)* - Optional sender name or app filter.

## reply_message
Draft a reply to a recent message notification. Always asks the user for confirmation before sending.

**Parameters**
- `target` *(string, required)* - Recipient name.
- `text` *(string, required)* - Message body to send.
- `app` *(string)* - App name (e.g. `whatsapp`, `telegram`, `instagram`).

## send_sms
Draft an SMS message. Always asks the user for confirmation before sending.

**Parameters**
- `target` *(string, required)* - Recipient phone number.
- `text` *(string, required)* - SMS message body.

## get_calendar
List upcoming calendar events.

**Parameters**
- `limit` *(integer)* - Maximum events to return. Defaults to `5`.

## add_calendar_event
Add a new calendar event.

**Parameters**
- `target` *(string, required)* - Event title.
- `title` *(string)* - Same as `target` if `target` is omitted.
- `hour` *(integer, required)* - Start hour in 24-hour format (`0` to `23`). Never guess a time.
- `minute` *(integer)* - Start minute (`0` to `59`). Defaults to `0`.
- `date` *(string)* - Event date (`YYYY-MM-DD`).
- `tomorrow` *(boolean)* - `true` if the event is tomorrow.

## edit_event
Draft an edit to an existing upcoming calendar event. Always requires user confirmation.

**Parameters**
- `target` *(string, required)* - Existing event title to match.
- `new_title` *(string)* - Updated event title.
- `date` *(string)* - Updated date (`YYYY-MM-DD`).
- `tomorrow` *(boolean)* - `true` to move to tomorrow.
- `hour` *(integer)* - Updated hour (`0` to `23`).
- `minute` *(integer)* - Updated minute (`0` to `59`).

## delete_event
Draft deletion of an existing upcoming calendar event. Always requires user confirmation.

**Parameters**
- `target` *(string, required)* - Event title to delete.

## add_task
Create a reminder task.

**Parameters**
- `title` *(string, required)* - Reminder text.
- `target` *(string)* - Same as `title` if `title` is omitted.
- `mode` *(string)* - Set to `in` for relative delays using `minutes`.
- `minutes` *(integer)* - Delay in minutes when `mode` is `in`.
- `hour` *(integer)* - Hour in 24-hour format (`0` to `23`).
- `minute` *(integer)* - Minute (`0` to `59`). Defaults to `0`.
- `tomorrow` *(boolean)* - `true` if one-time reminder is tomorrow.
- `repeat` *(string)* - One of `none`, `daily`, `weekly`. Defaults to `none`.
- `days` *(string)* - Comma-separated weekday numbers (`1` to `7`) when `repeat` is `weekly`.

## list_tasks
List saved reminder tasks.

**Parameters**
- None

## edit_task
Draft an edit to an existing reminder task. Always requires user confirmation.

**Parameters**
- `target` *(string, required)* - Existing task title to match.
- `new_title` *(string)* - Updated task title.
- `hour` *(integer)* - Updated hour (`0` to `23`).
- `minute` *(integer)* - Updated minute (`0` to `59`).
- `tomorrow` *(boolean)* - `true` to move to tomorrow.

## delete_task
Draft deletion of an existing reminder task. Always requires user confirmation.

**Parameters**
- `target` *(string, required)* - Task title to delete.
</ifm|tools>

When calling tools, you MUST follow the tool-call format below:
Wrap all tool calls in a single <ifm|tool_calls></ifm|tool_calls> block. For each call, write the function name at the start of <ifm|tool_call>, followed by paired <ifm|arg_key> and <ifm|arg_value> tags for each argument:
<ifm|tool_calls>
<ifm|tool_call>tool_name
<ifm|arg_key>arg_name</ifm|arg_key>
<ifm|arg_value>arg_value</ifm|arg_value>
</ifm|tool_call>
</ifm|tool_calls>
String and scalar parameters should be written as plain text. Array and object parameters should be written as JSON literals.
""".trimIndent()
}
