import Shared
import SwiftUI

/// One album of the library, as the filters list it.
struct AlbumLine: Identifiable, Equatable {
    let name: String
    let count: Int
    var id: String { name }
}

/// The player's photo filters, set in the lobby before the game (decision D1), as on Android.
/// Each change applies at once. The album names come from this phone and are shown only here.
struct ImportFiltersView: View {
    let filters: ImportFilters
    let albums: [AlbumLine]
    /// False when the player shares no library: there is no album to choose from.
    let canChooseAlbums: Bool
    let onChange: (ImportFilters) -> Void
    let onDone: () -> Void
    /// The categories this phone can find, by name ("document", "screen"); none without Vision.
    var categories: [String] = []
    /// Where the sorting of the library stands (issue #49); nil before it starts.
    var analysis: AnalysisProgress? = nil
    /// Sorts the library again from the start; nil hides the sorting settings.
    var onAnalyzeAgain: (() -> Void)? = nil
    /// Forgets the sorting; nil hides the sorting settings.
    var onClearAnalysis: (() -> Void)? = nil
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ScreenBackground {
            VStack(alignment: .leading, spacing: 8) {
                Page {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Photo filters").font(.title2.bold()).wrapping().padding(.bottom, 8)
                        // EXPERIMENT (issue #52): grey text at the body size; the sorting note keeps the
                        // subheadline size, to compare their audits.
                        Text("Your photos are drawn at random among those these filters keep. Your albums stay on this phone.")
                            .foregroundStyle(Palette.textSecondary)
                            .wrapping()
                            .padding(.bottom, 16)
                        // EXPERIMENT (issue #52): three ways to draw a switch row, to compare their audits.
                        ChoiceRow(label: "Leave out screenshots", control: .toggle(filters.excludeScreenshots), layout: .native) {
                            onChange(change(excludeScreenshots: !filters.excludeScreenshots))
                        }
                        ChoiceRow(label: "Leave out selfies", control: .toggle(filters.excludeSelfies), layout: .split) {
                            onChange(change(excludeSelfies: !filters.excludeSelfies))
                        }
                        ForEach(categories, id: \.self) { name in
                            ChoiceRow(label: Self.categoryLabel(name), control: .toggle(filters.excludesCategory(name: name))) {
                                onChange(filters.togglingCategory(name: name))
                            }
                            .accessibilityIdentifier("category_\(name)")
                        }
                        heading("Taken")
                        ForEach(Self.periods, id: \.0) { period, label in
                            ChoiceRow(label: label, control: .radio(filters.period == period)) { onChange(change(period: period)) }
                        }
                        heading("Albums")
                        ForEach(Self.albumChoices, id: \.0) { choice, label in
                            ChoiceRow(label: label, control: .radio(filters.albumChoice == choice)) { onChange(change(albumChoice: choice)) }
                        }
                        if filters.albumChoice != .all {
                            albumList
                        }
                        if !categories.isEmpty, let onAnalyzeAgain, let onClearAnalysis {
                            heading("Photo sorting")
                            note(Self.analysisStatus(analysis), color: Palette.textSecondary)
                            // Side by side, or one under the other at the largest text sizes.
                            let row = typeSize.isAccessibilitySize
                                ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 24))
                            row {
                                Button("Sort again", action: onAnalyzeAgain).accessibilityIdentifier("analysis_again")
                                Button("Forget the sorting", action: onClearAnalysis).accessibilityIdentifier("analysis_clear")
                            }
                            .font(.body.weight(.semibold))
                            .foregroundStyle(Palette.secondary)
                            .padding(.vertical, 4)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                HStack {
                    Spacer()
                    Button("Done", action: onDone).buttonStyle(GameButtonStyle())
                        .frame(width: typeSize.isAccessibilitySize ? nil : 140)
                        .accessibilityIdentifier("filters_done")
                }
            }
        }
    }

    @ViewBuilder
    private var albumList: some View {
        if !canChooseAlbums || albums.isEmpty {
            note("Allow access to your library to choose albums.", color: Palette.textSecondary)
        } else {
            if filters.albumChoice == .only && !albums.contains(where: { filters.chosenAlbums.contains($0.name) }) {
                note("Choose at least one album.", color: Palette.error)
            }
            ForEach(albums) { album in
                ChoiceRow(label: "\(album.name) (\(album.count))", control: .check(filters.chosenAlbums.contains(album.name))) {
                    onChange(filters.togglingAlbum(name: album.name))
                }
            }
        }
    }

    private func heading(_ text: String) -> some View {
        Text(text).font(.headline).wrapping().padding(.top, 16).padding(.bottom, 4)
    }

    private func note(_ text: String, color: Color) -> some View {
        Text(text).font(.subheadline).foregroundStyle(color).wrapping().padding(.vertical, 4)
    }

    private func change(
        period: ImportPeriod? = nil, albumChoice: AlbumChoice? = nil, excludeScreenshots: Bool? = nil, excludeSelfies: Bool? = nil
    ) -> ImportFilters {
        filters.changing(
            period: period,
            albumChoice: albumChoice,
            excludeScreenshots: excludeScreenshots.map { KotlinBoolean(value: $0) },
            excludeSelfies: excludeSelfies.map { KotlinBoolean(value: $0) }
        )
    }

    /// What the player reads for a category, as on Android.
    static func categoryLabel(_ name: String) -> String {
        switch name {
        case "document": return "Leave out documents and papers"
        case "screen": return "Leave out photos of screens"
        case "receipt": return "Leave out receipts"
        case "whiteboard": return "Leave out whiteboards"
        default: return "Leave out other detected photos"
        }
    }

    /// Where the sorting of the library stands, as on Android.
    static func analysisStatus(_ analysis: AnalysisProgress?) -> String {
        guard let analysis else {
            return "Your photos are sorted on this phone while you wait in the lobby. The result stays on this phone."
        }
        if analysis.classifierFailed { return "Photos could not be sorted on this phone. They are all kept." }
        if analysis.done { return "Your photos are sorted. Only new photos will be sorted next time." }
        return "Sorting your photos: \(analysis.analyzed) of \(analysis.toAnalyze)"
    }

    static let periods: [(ImportPeriod, String)] = [
        (.anyTime, "At any time"),
        (.lastMonth, "In the last month"),
        (.lastYear, "In the last year"),
        (.last3Years, "In the last 3 years"),
    ]

    static let albumChoices: [(AlbumChoice, String)] = [
        (.all, "All albums"),
        (.only, "Only these albums"),
        (.except, "All albums but these"),
    ]
}

/// A whole row that toggles: the control in front only shows the state. Drawn by SwiftUI alone,
/// so that the screenshot tests see it (`drawnAsImage`).
struct ChoiceRow: View {
    enum Control {
        case toggle(Bool)
        case radio(Bool)
        case check(Bool)

        var isOn: Bool {
            switch self {
            case .toggle(let on), .radio(let on), .check(let on): return on
            }
        }
    }

    /// EXPERIMENT (issue #52): the whole row as one button, the control beside a button that holds
    /// the text alone, or the system's switch.
    enum Layout { case whole, split, native }

    let label: String
    let control: Control
    var layout: Layout = .whole
    let action: () -> Void

    var body: some View {
        switch layout {
        case .whole:
            Button(action: action) {
                HStack(spacing: 12) {
                    indicator.frame(width: 44, alignment: .leading)
                    Text(label).font(.body).multilineTextAlignment(.leading).wrapping()
                    Spacer(minLength: 0)
                }
                .padding(.vertical, 8)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(control.isOn ? .isSelected : [])
        case .split:
            HStack(spacing: 12) {
                indicator
                    .frame(width: 44, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: action)
                    .accessibilityHidden(true)
                Button(action: action) {
                    HStack(spacing: 0) {
                        Text(label).font(.body).multilineTextAlignment(.leading).wrapping()
                        Spacer(minLength: 0)
                    }
                    .padding(.vertical, 8)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(control.isOn ? .isSelected : [])
            }
        case .native:
            Toggle(isOn: Binding(get: { control.isOn }, set: { _ in action() })) {
                Text(label).font(.body).wrapping()
            }
            .tint(Palette.secondary)
            .padding(.vertical, 8)
        }
    }

    @ViewBuilder
    private var indicator: some View {
        switch control {
        case .toggle(let on):
            // As Material's switch on Android: filled with the accent when on, outlined when off.
            Capsule()
                .fill(on ? Palette.secondary : Color.clear)
                .overlay(Capsule().strokeBorder(on ? Color.clear : Palette.textSecondary, lineWidth: 2))
                .frame(width: 44, height: 26)
                .overlay(alignment: on ? .trailing : .leading) {
                    Circle().fill(on ? Palette.background : Palette.textSecondary).padding(on ? 3 : 6)
                }
        case .radio(let on):
            Image(systemName: on ? "largecircle.fill.circle" : "circle")
                .font(.title3)
                .foregroundStyle(on ? Palette.secondary : Palette.textSecondary)
        case .check(let on):
            Image(systemName: on ? "checkmark.square.fill" : "square")
                .font(.title3)
                .foregroundStyle(on ? Palette.secondary : Palette.textSecondary)
        }
    }
}
