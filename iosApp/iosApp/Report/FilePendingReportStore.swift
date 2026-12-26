import Foundation
import Shared

/// The report that waits for a network (issue #53), as on Android: one private file, left out of
/// iCloud and computer backups.
final class FilePendingReportStore: NSObject, PendingReportStore {
    private let file: PrivateFile

    init(url: URL) {
        file = PrivateFile(url: url)
    }

    static func forApp() -> FilePendingReportStore {
        FilePendingReportStore(url: PrivateFile.appDirectory.appendingPathComponent("pending-bug-report.json"))
    }

    func read() -> String? { file.read() }

    /// A report that could not be kept is read back as none: the controller says so to the player.
    func write(payload: String) { file.write(payload) }

    func delete() { file.delete() }
}
