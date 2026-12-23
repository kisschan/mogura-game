package com.moguru.game.android

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.model.Position
import com.moguru.game.wifi.WifiSeatKind
import com.moguru.game.wifi.WifiStartBlocker

/** Wi-Fi play as this device shows it (requirements 17). Empty while no Wi-Fi screen or match is open. */
data class AndroidWifiUiState(
    /** This device can go back to a room or match it joined: 「Wi-Fi対戦に戻る」 is offered (17.2). */
    val canReturn: Boolean = false,
    /** 「部屋に参加する」 or 「Wi-Fi対戦に戻る」 is open. */
    val join: AndroidWifiJoinUiState? = null,
    /** The room before its match starts. */
    val room: AndroidWifiRoomUiState? = null,
    /** The match on the play screen. */
    val play: AndroidWifiPlayUiState? = null,
    /** Why Wi-Fi play could not begin or go on, until the user has read it. */
    val notice: AndroidWifiNotice? = null,
    /**
     * Changes with every operation and every result shown in a room or a running match: the screen
     * stays on for ten minutes after each (17.5). Null lets the screen turn off as usual.
     */
    val activity: Long? = null,
)

enum class AndroidWifiNotice {
    /** The device is not on a Wi-Fi network, so no room can be opened, joined or resumed (17.2). */
    OFFLINE,

    /** The host took this device's seat away (17.3). */
    REMOVED,

    /** The host closed the room (17.3, 17.6). */
    CLOSED,

    /** What the host sent could not be trusted; nothing reconnects by itself (17.8). */
    INVALID,

    /** No seat belongs to this device any more (17.6). */
    NO_SEAT,
    VERSION,
}

data class AndroidWifiJoinUiState(
    val rooms: List<AndroidWifiFoundRoomUiState>,
    val offline: Boolean,
    /** A room was chosen and has not answered yet. */
    val connecting: Boolean,
    /** Opened with 「Wi-Fi対戦に戻る」. */
    val returning: Boolean,
    /**
     * This device's own room is entered when it is found. One that does not answer is not tried again by itself
     * until something changes. Over when a host has refused, or the user has given the match up.
     */
    val automatic: Boolean,
    val failure: AndroidWifiJoinFailure?,
    /** Entering the chosen room gives up the match this device could return to; the user is asked first (17.7). */
    val confirmOtherMatch: Boolean,
    /** This device holds something to return with, which the user may delete (17.6). */
    val canForget: Boolean,
)

data class AndroidWifiFoundRoomUiState(
    /** Tells the rooms of one list apart; passed back to join one. Not shown. */
    val key: String,
    /** Four digits. */
    val roomNumber: String,
    val openSeats: Int,
    /** The room or match this device can return to: shown as 「参加中」. */
    val mine: Boolean,
)

/** Why a room was not entered (17.2). */
enum class AndroidWifiJoinFailure {
    FULL,
    IN_GAME,
    VERSION,
    UNREACHABLE,
    NO_SEAT,
    INVALID,

    /** What was typed is not an address. */
    BAD_ADDRESS,

    /** The typed address is outside the Wi-Fi network this device is on. */
    OTHER_NETWORK,
}

data class AndroidWifiRoomUiState(
    /** This device opened the room and sets it up. */
    val host: Boolean,
    /** Host only: the four digits that tell the room apart. */
    val roomNumber: String?,
    /** Host only: what to type in on a device that does not list the room; null while the room cannot be reached. */
    val address: String?,
    val seats: List<AndroidWifiSeatUiState>,
    /** The seat of the person at this device. */
    val mySeat: Int,
    /** Host only: why the match cannot start yet. */
    val startBlocker: WifiStartBlocker?,
    val offline: Boolean,
    /** Participant only: no connection to the host right now (17.3). */
    val waitingForHost: Boolean,
    /** Host only: seats whose participants the change asked for would take out of the room (17.3). */
    val confirmRemoval: List<Int>,
)

data class AndroidWifiSeatUiState(
    val seatIndex: Int,
    val kind: WifiSeatKind,
    val playerId: Int,
    val name: String,
    val nestPosition: Position,
    val cpuDifficulty: CpuDifficulty,
    /** A participant seat that a device has joined. Host and CPU seats always are. */
    val occupied: Boolean,
    val connected: Boolean,
    val isStartPlayer: Boolean,
)

data class AndroidWifiPlayUiState(
    val host: Boolean,
    /** Host only, as in the room: what to type in on a device that does not list the match. */
    val address: String?,
    /** The mole of the person at this device. */
    val playerId: Int,
    /** Why play waits, to show in front of the board (17.6); empty while it goes on and after the match. */
    val pauses: List<AndroidWifiPause>,
    /** Moles still in the match whose devices are away (17.6 a). */
    val awayPlayerIds: List<Int>,
)

enum class AndroidWifiPause {
    /** This device is not on a Wi-Fi network. */
    OFFLINE,

    /** A participant's device has no connection to the host (17.6 b). */
    HOST_AWAY,

    /** 17.6 a. */
    PARTICIPANT_AWAY,

    /** 17.6 c, on participants' devices. */
    HOST_SCREEN,

    /** 17.6 d, on participants' devices. */
    HOST_SAVE,

    /** The host has to restart a stopped CPU (17.6), on participants' devices. */
    HOST_CPU,
}
