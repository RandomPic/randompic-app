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
                        // In white: in grey, on this page alone, the accessibility audit failed it run
                        // after run, though it reads 7:1 (issue #52).
                        Text("Your photos are drawn at random among those these filters keep. Your albums stay on this phone.")
                            .font(.subheadline)
                            .wrapping()
                            .padding(.bottom, 16)
                        ChoiceRow(label: String(localized: "Leave out screenshots"), control: .toggle(filters.excludeScreenshots)) {
                            onChange(change(excludeScreenshots: !filters.excludeScreenshots))
                        }
                        ChoiceRow(label: String(localized: "Leave out selfies"), control: .toggle(filters.excludeSelfies)) {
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
                            note(Self.analysisStatus(analysis), color: Palette.text)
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
            note(String(localized: "Allow access to your library to choose albums."), color: Palette.text)
        } else {
            if filters.albumChoice == .only && !albums.contains(where: { filters.chosenAlbums.contains($0.name) }) {
                note(String(localized: "Choose at least one album."), color: Palette.error)
            }
            ForEach(albums) { album in
                ChoiceRow(label: "\(album.name) (\(album.count))", control: .check(filters.chosenAlbums.contains(album.name))) {
                    onChange(filters.togglingAlbum(name: album.name))
                }
            }
        }
    }

    private func heading(_ text: LocalizedStringKey) -> some View {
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
        case "document": return String(localized: "Leave out documents and papers")
        case "screen": return String(localized: "Leave out photos of screens")
        case "receipt": return String(localized: "Leave out receipts")
        case "whiteboard": return String(localized: "Leave out whiteboards")
        default: return String(localized: "Leave out other detected photos")
        }
    }

    /// Where the sorting of the library stands, as on Android.
    static func analysisStatus(_ analysis: AnalysisProgress?) -> String {
        guard let analysis else {
            return String(localized: "Your photos are sorted on this phone while you wait in the lobby. The result stays on this phone.")
        }
        if analysis.classifierFailed { return String(localized: "Photos could not be sorted on this phone. They are all kept.") }
        if analysis.done { return String(localized: "Your photos are sorted. Only new photos will be sorted next time.") }
        return String(localized: "Sorting your photos: \(Int(analysis.analyzed)) of \(Int(analysis.toAnalyze))")
    }

    static let periods: [(ImportPeriod, String)] = [
        (.anyTime, String(localized: "At any time")),
        (.lastMonth, String(localized: "In the last month")),
        (.lastYear, String(localized: "In the last year")),
        (.last3Years, String(localized: "In the last 3 years")),
    ]

    static let albumChoices: [(AlbumChoice, String)] = [
        (.all, String(localized: "All albums")),
        (.only, String(localized: "Only these albums")),
        (.except, String(localized: "All albums but these")),
    ]
}

/// A row of the filters: the system's switch for what is left out, a whole row that chooses for the
/// rest, its symbol in front only showing the state.
///
/// The system's switch, as Android's Material one, which VoiceOver announces as a switch: drawn by
/// SwiftUI as a capsule inside the row's button, the accessibility audit failed the row's white text
/// (18:1) run after run, and passed the system's switch in its place (issue #52).
struct ChoiceRow: View {
    enum Control {
        case toggle(Bool)
        case radio(Bool)
        case check(Bool)
    }

    let label: String
    let control: Control
    let action: () -> Void
    @Environment(\.drawnAsImage) var drawnAsImage

    var body: some View {
        switch control {
        case .toggle(let on):
            switchRow(on)
        case .radio(let on):
            choiceButton(symbol: on ? "largecircle.fill.circle" : "circle", on: on)
        case .check(let on):
            choiceButton(symbol: on ? "checkmark.square.fill" : "square", on: on)
        }
    }

    @ViewBuilder
    private func switchRow(_ on: Bool) -> some View {
        if drawnAsImage {
            // `ImageRenderer` cannot draw the system's switch: a likeness of it.
            HStack(spacing: 12) {
                text
                Spacer(minLength: 0)
                Capsule()
                    .fill(on ? Palette.secondary : Palette.surfaceDisabled)
                    .frame(width: 51, height: 31)
                    .overlay(alignment: on ? .trailing : .leading) { Circle().fill(.white).padding(2) }
            }
            .padding(.vertical, 8)
        } else {
            Toggle(isOn: Binding(get: { on }, set: { _ in action() })) { text }
                .tint(Palette.secondary)
                .padding(.vertical, 8)
        }
    }

    private func choiceButton(symbol: String, on: Bool) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol)
                    .font(.title3)
                    .foregroundStyle(on ? Palette.secondary : Palette.textSecondary)
                    .frame(width: 44, alignment: .leading)
                text
                Spacer(minLength: 0)
            }
            .padding(.vertical, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private var text: some View {
        Text(label).font(.body).multilineTextAlignment(.leading).wrapping()
    }
}
