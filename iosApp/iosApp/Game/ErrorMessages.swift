import Shared

/// The message the player reads for an error, as on Android. Shared code holds no text: the screens
/// word it. A photo shortage names the players who must import more (spec §4).
func errorText(_ error: GameError) -> String {
    if let host = error as? GameErrorHost {
        switch host.error {
        case is HostErrorNotEnoughPlayers:
            return String(localized: "Need at least 2 players to start a game.")
        case let shortage as HostErrorNotEnoughPhotos:
            let names = shortage.playerNames
            return names.isEmpty
                ? String(localized: "Not enough photos imported to start this mode.")
                : String(localized: "Not enough photos to start: \(names.joined(separator: ", ")) must import more.")
        case let failure as HostErrorTransport:
            return transportText(failure.operation)
        default:
            return String(localized: "Something went wrong.")
        }
    }
    if let guest = error as? GameErrorGuest {
        switch guest.error {
        case is ClientErrorConnectionDeclined: return String(localized: "Connection was declined.")
        case is ClientErrorHostLost: return String(localized: "Lost connection to the host. If the game is still on, join it again to take your place back.")
        case is ClientErrorHostEndedSession: return String(localized: "The host ended the session.")
        case is ClientErrorGameInProgress: return String(localized: "This game has already started. Join once it is back in the lobby.")
        case is ClientErrorPlayerIdRejected: return String(localized: "The host refused this phone. Try joining again.")
        case is ClientErrorHostSilent:
            return String(localized: "The host does not answer. Check that both phones have the same version of RandomPic, then try again.")
        case let failure as ClientErrorTransport: return transportText(failure.operation)
        default: return String(localized: "Something went wrong.")
        }
    }
    switch error {
    case is GameErrorSessionLost:
        return String(localized: "The game stopped while the app was in the background. Host or join a game again.")
    case is GameErrorGalleryShort:
        return String(localized: "Not enough photos found in your gallery. Share more, or pick the rest yourself.")
    case let unreadable as GameErrorPhotosUnreadable:
        // The count comes last: no plural to agree with.
        return String(localized: "Photos left out because they could not be read, such as those kept only in iCloud: \(Int(unreadable.count)).")
    case is GameErrorSortingUnavailable:
        return String(localized: "Your photos could not be sorted on this phone: documents and screens may come up.")
    default:
        return String(localized: "Something went wrong.")
    }
}

private func transportText(_ operation: TransportOperation) -> String {
    switch operation {
    case .startAdvertising, .startDiscovery:
        return String(localized: "Could not use the radio. Check that Bluetooth and Wi-Fi are on.")
    case .requestConnection, .acceptConnection, .rejectConnection, .connect:
        return String(localized: "The connection failed. Try again.")
    case .send, .broadcast:
        return String(localized: "A message could not be sent.")
    default:
        return String(localized: "A photo could not be transferred.")
    }
}
