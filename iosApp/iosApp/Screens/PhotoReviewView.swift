import SwiftUI
import UIKit

/// A photo of the review: where it is read, and whether it came to replace one taken out.
struct ReviewLine: Identifiable, Equatable {
    let uri: String
    var isNew = false

    var id: String { uri }
}

/// The photos drawn for the player, reviewed before any of them is sent (decision D1, amended on
/// 13 Dec. 2026, issue #207): a tap takes a photo out and another takes its place, a long press
/// shows it large. The player can take any photo out, never choose one. Nothing about a photo is
/// shown but the photo itself: no date, album or file name (spec §4). The same screen as Android's.
struct PhotoReviewView: View {
    let photos: [ReviewLine]
    /// The photos the pool should hold to reach the session's minimum.
    let wanted: Int
    /// True while photos are being drawn: confirming waits.
    var drawing = false
    var canUndo = false
    /// True for the new photos of a renewal, reviewed alone.
    var renewal = false
    let onTurnDown: (String) -> Void
    let onUndo: () -> Void
    let onConfirm: () -> Void
    let onBack: () -> Void
    /// The system picker, offered while the pool is short; nil where there is none to offer.
    var onPickMore: (() -> Void)?
    var onFilters: (() -> Void)?
    /// The photo shown large for VoiceOver's "Enlarge", until closed.
    @State var enlarged: String?
    @Environment(\.drawnAsImage) var drawnAsImage
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ZStack {
            ScreenBackground {
                VStack(spacing: 0) {
                    topBar.padding(.bottom, 8)
                    scrolling {
                        VStack(alignment: .leading, spacing: 0) {
                            header.padding(.bottom, 16)
                            grid
                            // At the largest text sizes the buttons scroll with the photos, as in the lobby.
                            if typeSize.isAccessibilitySize {
                                actions.padding(.top, 16)
                            }
                        }
                    }
                    if !typeSize.isAccessibilitySize {
                        actions.padding(.top, 16)
                    }
                }
            }
            // While a photo is shown large, it is all VoiceOver reaches.
            .accessibilityHidden(enlarged != nil)
            if let enlarged {
                EnlargedPhotoView(uri: enlarged) { self.enlarged = nil }
            }
        }
    }

    /// Side by side, or one under the other at the largest text sizes. Not the lobby's shared
    /// layout: here the photos take what the bar leaves, and a spacer in a column would take half.
    @ViewBuilder
    private var topBar: some View {
        let back = Button("Back", action: onBack).accessibilityIdentifier("review_back")
        let filters = onFilters.map { Button("Photo filters", action: $0).wrapping().accessibilityIdentifier("photo_filters") }
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 8) {
                back
                filters
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack {
                back
                Spacer(minLength: 0)
                filters
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            (renewal ? Text("Your new photos") : Text("Your photos")).font(.largeTitle.bold()).wrapping()
            HStack(spacing: 8) {
                Text("\(photos.count) of \(wanted) photos").font(.headline)
                    .foregroundStyle(photos.count < wanted ? Palette.error : Palette.text)
                    .wrapping()
                // A spinner is drawn by UIKit: in an image, it would come out as a placeholder.
                if drawing && !drawnAsImage {
                    ProgressView().tint(Palette.secondary)
                }
            }
            Group {
                Text("Tap a photo to take it out: another one takes its place. Press and hold a photo to see it large.")
                Text("Only these photos can come up in the game, and a photo leaves your phone only if a round draws it.")
                Text("Keep your screen to yourself.")
            }
            .font(.subheadline)
            .foregroundStyle(Palette.textSecondary)
            .wrapping()
            if drawing && photos.isEmpty {
                Text("Drawing your photos at random…").font(.headline).multilineTextAlignment(.center).wrapping()
                    .frame(maxWidth: .infinity)
                    .padding(.top, 24)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var grid: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 100), spacing: 8)], spacing: 8) {
            ForEach(Array(photos.enumerated()), id: \.element.id) { index, photo in
                thumbnail(photo, position: index + 1)
            }
        }
    }

    private func thumbnail(_ photo: ReviewLine, position: Int) -> some View {
        Button { onTurnDown(photo.uri) } label: {
            ReviewThumbnail(photo: photo)
        }
        .buttonStyle(.plain)
        .largeOnLongPress(photo.uri, enabled: !drawnAsImage, takeOut: { onTurnDown(photo.uri) })
        .accessibilityLabel(photo.isNew ? Text("New photo \(position) of \(photos.count)") : Text("Photo \(position) of \(photos.count)"))
        .accessibilityHint(Text("Takes it out: another one takes its place."))
        .accessibilityAction(named: Text("Enlarge")) { enlarged = photo.uri }
        .accessibilityIdentifier("review_photo_\(position - 1)")
        // Over the button, not in it: inside the part that the long press lifts, the accessibility
        // audit found the mark's text apart from the photo, its size only partly following the
        // player's text size, even hidden from VoiceOver (PR 215).
        .overlay(alignment: .topLeading) {
            if photo.isNew { NewMark() }
        }
    }

    private var actions: some View {
        VStack(spacing: 0) {
            HStack {
                Button("Undo", action: onUndo).buttonStyle(TextButtonStyle()).disabled(!canUndo)
                    .accessibilityIdentifier("undo_turn_down")
                Spacer(minLength: 16)
                if let onPickMore, photos.count < wanted {
                    Button("Pick more photos", action: onPickMore).buttonStyle(TextButtonStyle())
                        .multilineTextAlignment(.trailing)
                        .accessibilityIdentifier("pick_more_photos")
                }
            }
            .padding(.bottom, 8)
            Button("CONFIRM MY \(photos.count) PHOTOS", action: onConfirm)
                .buttonStyle(GameButtonStyle())
                .disabled(photos.isEmpty || drawing)
                .accessibilityIdentifier("confirm_photos")
        }
    }

    @ViewBuilder
    private func scrolling<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        if drawnAsImage {
            // No scroll view can be drawn into an image: the top of the page. Without a minimum
            // height of 0, the frame would take the whole page's height and push the rest away.
            content().frame(maxWidth: .infinity, minHeight: 0, maxHeight: .infinity, alignment: .top).clipped()
        } else {
            ScrollView { content() }
        }
    }
}

/// A photo of the grid, square.
struct ReviewThumbnail: View {
    let photo: ReviewLine

    var body: some View {
        PhotoImage(uri: photo.uri, side: PhotoThumbnails.gridSide)
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

/// The mark of a photo that replaced one taken out. Taps go through it to the photo, and VoiceOver
/// says "New photo" in the photo's label already.
struct NewMark: View {
    var body: some View {
        Text("NEW")
            .font(.caption.bold())
            // Whole at every text size, past the photo's edge if it must.
            .fixedSize()
            .foregroundStyle(Palette.text)
            .padding(.horizontal, 8)
            .padding(.vertical, 2)
            .background(Capsule().fill(Palette.primary))
            .padding(6)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// A photo of the review on a card of the app's colour, which shows while the photo is read.
struct PhotoImage: View {
    let uri: String
    let side: Int
    /// Fills its frame, cropped, or fits whole in it.
    var fill = true
    @State var image: UIImage?
    @Environment(\.drawnAsImage) var drawnAsImage

    var body: some View {
        // The card sets the size; the photo covers it as an overlay, so that its own shape never
        // pushes the card past its frame.
        Rectangle().fill(fill ? Palette.surfaceVariant : Color.clear)
            .overlay {
                // Drawn into an image, the view has no time to load: it decodes at once.
                if let image = image ?? (drawnAsImage ? PhotoThumbnails.decodeFile(uri, side: side, fill: fill) : nil) {
                    if fill {
                        Image(uiImage: image).resizable().scaledToFill()
                    } else {
                        Image(uiImage: image).resizable().scaledToFit()
                    }
                }
            }
            .clipped()
            .task(id: uri) { image = await PhotoThumbnails.image(uri, side: side, fill: fill) }
    }
}

/// A photo shown large over the review, for VoiceOver's "Enlarge": a tap anywhere closes it.
struct EnlargedPhotoView: View {
    let uri: String
    let onClose: () -> Void

    var body: some View {
        Button(action: onClose) {
            ZStack {
                Color.black.opacity(0.96).ignoresSafeArea()
                PhotoImage(uri: uri, side: PhotoThumbnails.largeSide, fill: false).padding(16)
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("Enlarged photo"))
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(named: Text("Close"), onClose)
        .accessibilityAction(.escape, onClose)
        .accessibilityIdentifier("enlarged_photo")
    }
}

private extension View {
    /// The system's long-press preview: the photo large while the finger stays down, with taking it
    /// out as its one action. Left out of the screenshots, where nothing can be pressed.
    @ViewBuilder
    func largeOnLongPress(_ uri: String, enabled: Bool, takeOut: @escaping () -> Void) -> some View {
        if enabled {
            contextMenu {
                Button("Take out", role: .destructive, action: takeOut)
            } preview: {
                PhotoImage(uri: uri, side: PhotoThumbnails.largeSide, fill: false)
                    .frame(width: 360, height: 480)
            }
        } else {
            self
        }
    }
}
