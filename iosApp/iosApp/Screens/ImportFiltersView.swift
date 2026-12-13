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

    var body: some View {
        ScreenBackground {
            VStack(alignment: .leading, spacing: 8) {
                Text("Photo filters").font(.title2.bold())
                Text("Your photos are drawn at random among those these filters keep. Your albums stay on this phone.")
                    .font(.subheadline)
                    .foregroundStyle(Palette.textSecondary)
                    .padding(.bottom, 8)
                Scrolling {
                    VStack(alignment: .leading, spacing: 2) {
                        ChoiceRow(label: "Leave out screenshots", control: .toggle(filters.excludeScreenshots)) {
                            onChange(change(excludeScreenshots: !filters.excludeScreenshots))
                        }
                        ChoiceRow(label: "Leave out selfies", control: .toggle(filters.excludeSelfies)) {
                            onChange(change(excludeSelfies: !filters.excludeSelfies))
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
                    }
                }
                HStack {
                    Spacer()
                    Button("Done", action: onDone).buttonStyle(GameButtonStyle()).frame(width: 140)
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
        Text(text).font(.headline).padding(.top, 16).padding(.bottom, 4)
    }

    private func note(_ text: String, color: Color) -> some View {
        Text(text).font(.subheadline).foregroundStyle(color).padding(.vertical, 4)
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

    let label: String
    let control: Control
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                indicator.frame(width: 44, alignment: .leading)
                Text(label).font(.body).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(.vertical, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(control.isOn ? .isSelected : [])
    }

    @ViewBuilder
    private var indicator: some View {
        switch control {
        case .toggle(let on):
            Capsule()
                .fill(on ? Palette.primary : Palette.surfaceDisabled)
                .frame(width: 44, height: 26)
                .overlay(alignment: on ? .trailing : .leading) { Circle().fill(Palette.text).padding(3) }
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
