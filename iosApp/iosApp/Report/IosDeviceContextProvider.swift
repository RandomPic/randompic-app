import CoreBluetooth
import Photos
import Shared
import UIKit

/// What a report says of this iPhone (bug-reporting.md §6): its model, never its name or its ids.
final class IosDeviceContextProvider: NSObject, DeviceContextProvider {
    private let info: [String: Any]
    private let locale: Locale
    private let osVersion: String
    private let screen: CGSize

    @MainActor
    init(info: [String: Any] = Bundle.main.infoDictionary ?? [:], locale: Locale = .current) {
        self.info = info
        self.locale = locale
        osVersion = UIDevice.current.systemVersion
        screen = UIScreen.main.bounds.size
    }

    func appContext() -> AppContext {
        #if DEBUG
        let buildType = "debug"
        #else
        let buildType = "release"
        #endif
        return AppContext(
            versionName: info["CFBundleShortVersionString"] as? String ?? "unknown",
            versionCode: Int32(info["CFBundleVersion"] as? String ?? "") ?? 0,
            buildType: buildType,
            gitSha: info["GitSha"] as? String ?? "unknown"
        )
    }

    func deviceContext() -> DeviceContext {
        DeviceContext(
            platform: .ios,
            osVersion: osVersion,
            manufacturer: "Apple",
            model: Self.model,
            // Not its whole identifier, which can hold the player's regional preferences.
            locale: [locale.language.languageCode?.identifier, locale.region?.identifier].compactMap { $0 }.joined(separator: "-"),
            screenWidthDp: Int32(screen.width),
            screenHeightDp: Int32(screen.height),
            freeStorageMb: Self.freeStorageMb,
            apiLevel: nil,
            playServicesAvailable: nil
        )
    }

    /// iOS does not say whether the player allows the local network.
    func permissions() -> [PermissionState] {
        let library = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        return [
            PermissionState(kind: .photoLibrary, granted: library == .authorized),
            PermissionState(kind: .photoLibraryPartial, granted: library == .limited),
            PermissionState(kind: .bluetooth, granted: CBManager.authorization == .allowedAlways),
        ]
    }

    /// "iPhone17,1". A simulator says the iPhone it stands for: its own machine is the Mac.
    private static var model: String {
        if let simulated = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] { return simulated }
        var system = utsname()
        uname(&system)
        return withUnsafeBytes(of: system.machine) { String(decoding: $0.prefix(while: { $0 != 0 }), as: UTF8.self) }
    }

    /// Apple asks why an app reads this: PrivacyInfo.xcprivacy answers, for a report that the
    /// player chooses to send and in which they read it.
    private static var freeStorageMb: Int64 {
        let home = URL(fileURLWithPath: NSHomeDirectory())
        let values = try? home.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        return (values?.volumeAvailableCapacityForImportantUsage ?? 0) / (1024 * 1024)
    }
}
