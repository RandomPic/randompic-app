import Shared
import SwiftUI

/// The open source licenses (issue #142), as on Android: every library the app ships, with its
/// licenses, then the notices of the code that libraries embed. A tap shows the text; Back returns
/// to the list, and from the list to the start screen.
struct LicensesView: View {
    let notices: OpenSourceNotices
    /// The text of a license from its identifier, or nil for one the app does not carry, which the
    /// screen then names with its address.
    let licenseText: (String) -> String?
    let onBack: () -> Void
    /// What is open: a library's index, or a notice's after the libraries'; nil for the list.
    @State var open: Int? = nil

    var body: some View {
        ScreenBackground {
            if let open, let page = page(open) {
                LicenseTextPage(title: page.title, sections: page.sections) { self.open = nil }
            } else {
                list
            }
        }
    }

    private var list: some View {
        Page {
            VStack(alignment: .leading, spacing: 8) {
                BackButton(action: onBack)
                Text("Open source licenses").font(.title2.bold()).wrapping().accessibilityAddTraits(.isHeader)
                Text("RandomPic is made with these open source components. Tap one to read its license.")
                    .wrapping()
                SectionTitle(text: Text("Libraries"))
                ForEach(Array(notices.libraries.enumerated()), id: \.offset) { index, library in
                    LicenseRow(name: library.name, detail: Self.detail(of: library)) { open = index }
                        .accessibilityIdentifier("library_\(library.id)")
                }
                if !notices.embedded.isEmpty {
                    SectionTitle(text: Text("Code inside these libraries"))
                    ForEach(Array(notices.embedded.enumerated()), id: \.offset) { index, notice in
                        LicenseRow(name: notice.name, detail: inLibraries(notice)) { open = notices.libraries.count + index }
                            .accessibilityIdentifier("notice_\(notice.name)")
                    }
                }
                Spacer(minLength: 0)
            }
        }
    }

    /// The title and the texts of what is open.
    private func page(_ index: Int) -> (title: String, sections: [(String, [String])])? {
        if index < notices.libraries.count {
            let library = notices.libraries[index]
            return (library.name, library.licenses.map { license -> (String, [String]) in
                let text = licenseText(license.id) ?? String(localized: "\(license.name), to read at \(license.url ?? "")")
                return (license.name, Self.paragraphs(text))
            })
        }
        let embedded = index - notices.libraries.count
        guard embedded < notices.embedded.count else { return nil }
        let notice = notices.embedded[embedded]
        return (notice.name, [(inLibraries(notice), Self.paragraphs(notice.text))])
    }

    /// Where a notice comes from: the names of the libraries that carry it.
    private func inLibraries(_ notice: EmbeddedNotice) -> String {
        let names = notice.libraries.map { id in notices.libraries.first { $0.id == id }?.name ?? id }
        return String(localized: "In \(names.joined(separator: ", "))")
    }

    static func detail(of library: ShippedLibrary) -> String {
        ([library.version].compactMap { $0 } + library.licenses.map(\.name)).joined(separator: " · ")
    }

    /// The paragraphs of a license text, each made one line again: the texts come wrapped at about
    /// 70 characters for a terminal, which a phone's narrower screen would break again mid-line.
    static func paragraphs(_ text: String) -> [String] {
        var paragraphs: [String] = []
        var lines: [String] = []
        for line in text.components(separatedBy: "\n") {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty {
                if !lines.isEmpty { paragraphs.append(lines.joined(separator: " ")) }
                lines = []
            } else {
                lines.append(trimmed)
            }
        }
        if !lines.isEmpty { paragraphs.append(lines.joined(separator: " ")) }
        return paragraphs
    }
}

/// The text of a license or a notice, under the name of each license it holds.
private struct LicenseTextPage: View {
    let title: String
    let sections: [(String, [String])]
    let onBack: () -> Void

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 12) {
                BackButton(action: onBack)
                Text(verbatim: title).font(.title2.bold()).wrapping().accessibilityAddTraits(.isHeader)
                ForEach(Array(sections.enumerated()), id: \.offset) { _, section in
                    SectionTitle(text: Text(verbatim: section.0))
                    ForEach(Array(section.1.enumerated()), id: \.offset) { _, paragraph in
                        Text(verbatim: paragraph).font(.subheadline).wrapping()
                    }
                }
                Spacer(minLength: 0)
            }
        }
    }
}

private struct LicenseRow: View {
    let name: String
    let detail: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: name).font(.headline).wrapping()
                Text(verbatim: detail).font(.subheadline).foregroundStyle(Palette.textSecondary).wrapping()
            }
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(Text("Read the license"))
    }
}

struct SectionTitle: View {
    let text: Text

    var body: some View {
        text.font(.title3.bold()).wrapping().padding(.top, 16).accessibilityAddTraits(.isHeader)
    }
}

struct BackButton: View {
    var identifier = "licenses_back"
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Label("Back", systemImage: "chevron.left").font(.headline).foregroundStyle(Palette.text)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
        .accessibilityIdentifier(identifier)
    }
}

/// The data that the build copies into the app (`:shared:writeIosLicenses`, issue #142).
enum ShippedNotices {
    static let directory = Bundle.main.url(forResource: "licenses", withExtension: nil)

    /// Nil when the app has no data, or data it cannot read.
    static func read(from directory: URL? = ShippedNotices.directory) -> OpenSourceNotices? {
        guard let directory,
              let libraries = try? String(contentsOf: directory.appendingPathComponent("libraries.json"), encoding: .utf8),
              let notices = try? String(contentsOf: directory.appendingPathComponent("notices.json"), encoding: .utf8)
        else { return nil }
        return try? OpenSourceNotices.companion.parse(libraries: libraries, notices: notices)
    }

    static func licenseText(_ id: String, in directory: URL? = ShippedNotices.directory) -> String? {
        guard let directory else { return nil }
        return try? String(contentsOf: directory.appendingPathComponent("\(id).txt"), encoding: .utf8)
    }
}
