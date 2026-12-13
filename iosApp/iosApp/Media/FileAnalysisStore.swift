import Foundation
import Shared

/// Keeps the photo analyses in one private file (issue #49), as on Android, so that only the
/// photos added since are sorted next time. The file is left out of iCloud and computer backups:
/// it never leaves the phone. A write replaces the old file in one step, and an unreadable file
/// reads as none.
final class FileAnalysisStore: NSObject, AnalysisStore {
    let url: URL

    init(url: URL) {
        self.url = url
    }

    /// The app's file, in its Application Support folder.
    static func forApp() -> FileAnalysisStore {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return FileAnalysisStore(url: support.appendingPathComponent("photo-analysis.txt"))
    }

    func read() -> String? {
        try? String(contentsOf: url, encoding: .utf8)
    }

    func write(text: String) {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data(text.utf8).write(to: url, options: .atomic)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var file = url
            try file.setResourceValues(values)
        } catch {
            // A cache that cannot be written is sorted again next time: nothing is lost.
        }
    }

    func delete() {
        try? FileManager.default.removeItem(at: url)
    }
}
