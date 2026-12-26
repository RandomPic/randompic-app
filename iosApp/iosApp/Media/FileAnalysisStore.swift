import Foundation
import Shared

/// Keeps the photo analyses in one private file (issue #49), as on Android, so that only the
/// photos added since are sorted next time. The file is left out of iCloud and computer backups:
/// it never leaves the phone. A write replaces the old file in one step, and an unreadable file
/// reads as none.
final class FileAnalysisStore: NSObject, AnalysisStore {
    private let file: PrivateFile
    var url: URL { file.url }

    init(url: URL) {
        file = PrivateFile(url: url)
    }

    static func forApp() -> FileAnalysisStore {
        FileAnalysisStore(url: PrivateFile.appDirectory.appendingPathComponent("photo-analysis.txt"))
    }

    func read() -> String? { file.read() }

    /// A cache that cannot be written is sorted again next time: nothing is lost.
    func write(text: String) { file.write(text) }

    func delete() { file.delete() }
}

/// A text of the app's own, on this phone only: out of iCloud and computer backups.
struct PrivateFile {
    /// The app's Application Support folder.
    static var appDirectory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    }

    let url: URL

    /// Nil when there is none, or when it cannot be read.
    func read() -> String? {
        try? String(contentsOf: url, encoding: .utf8)
    }

    /// Replaces the old text in one step. A failure is left for `read` to show.
    func write(_ text: String) {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data(text.utf8).write(to: url, options: .atomic)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var file = url
            try file.setResourceValues(values)
        } catch {
            // See above.
        }
    }

    func delete() {
        try? FileManager.default.removeItem(at: url)
    }
}
