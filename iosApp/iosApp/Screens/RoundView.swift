import ImageIO
import SwiftUI
import UIKit

/// A round: the photo, the countdown, and the vote until this player has voted. Every player sees
/// the same screen, the photo's owner included, so it never gives the answer away (spec §1).
/// Until `isOpen`, the photo is on its way to the phones: they all show the same waiting screen, whoever
/// already has it (decision D9). `options` are the names the round offers, four at most by default.
struct RoundView: View {
    let photoURI: String?
    /// Changes with each round, so a new round starts with no choice.
    let roundKey: String
    let options: [PlayerLine]
    let hasVoted: Bool
    var isOpen = true
    /// When the round ends by this phone's own clock, in milliseconds, or nil when the mode has no timer.
    let deadlineMs: Int64?
    let onVote: (String) -> Void
    /// The time the countdown counts from; the screenshot tests fix it.
    var now: () -> Date = Date.init
    var progress = RoundProgress(number: 1)
    var isHost = false
    /// The way out, once confirmed (issue #235).
    var onLeave: () -> Void = {}

    @State var selected: String?
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        ScreenBackground {
            Page {
                VStack(spacing: 0) {
                    RoundHeader(progress: progress, isHost: isHost, onLeave: onLeave).padding(.bottom, 8)
                    // Fills what the vote leaves, and keeps a size of its own once the page scrolls.
                    RoundPhotoView(uri: photoURI, label: "Round photo", visible: isOpen).frame(minHeight: 240)
                    Spacer().frame(height: 16)
                    if !isOpen {
                        // In the countdown's place, so that nothing moves when the round opens.
                        Text("Sending the photo to every phone…").font(.headline).foregroundStyle(Palette.textSecondary)
                            .multilineTextAlignment(.center)
                            .wrapping()
                            .padding(.bottom, 8)
                    } else if let deadlineMs {
                        TimelineView(.periodic(from: .now, by: 1)) { _ in
                            let seconds = secondsUntil(deadlineMs: deadlineMs, now: now())
                            Text("\(seconds) seconds left")
                                .font(.headline)
                                .foregroundStyle(seconds <= 5 ? Palette.error : Palette.textSecondary)
                                .wrapping()
                        }
                        .padding(.bottom, 8)
                    }
                    if hasVoted {
                        Text("Vote submitted. Waiting for the others…").font(.headline).foregroundStyle(Palette.secondary)
                            .multilineTextAlignment(.center)
                            .wrapping()
                            .padding(.vertical, 32)
                    } else {
                        vote
                    }
                }
            }
        }
        .onChange(of: roundKey) { _ in selected = nil }
    }

    private var vote: some View {
        VStack(spacing: 12) {
            Text("Whose photo is this?").font(.title2.bold()).multilineTextAlignment(.center).wrapping()
            // Two names a row, one at the largest text sizes. Not a lazy grid: a name scrolled out of
            // sight would leave the screen, and with it the text size the audit follows.
            let columns = typeSize.isAccessibilitySize ? 1 : 2
            VStack(spacing: 12) {
                ForEach(Array(stride(from: 0, to: options.count, by: columns)), id: \.self) { start in
                    HStack(spacing: 12) {
                        ForEach(options[start..<min(start + columns, options.count)]) { option in
                            optionButton(option)
                        }
                        // An odd last name keeps the width of the others.
                        if options.count - start < columns {
                            Color.clear.frame(maxWidth: .infinity, maxHeight: 0)
                        }
                    }
                }
            }
            Button("SUBMIT VOTE") { selected.map(onVote) }
                .buttonStyle(GameButtonStyle())
                .disabled(selected == nil)
                .padding(.top, 4)
                .accessibilityIdentifier("submit_vote")
        }
    }

    private func optionButton(_ option: PlayerLine) -> some View {
        Button { selected = option.id } label: {
            Text(option.name)
                .font(selected == option.id ? .headline.bold() : .headline)
                .multilineTextAlignment(.center)
                .wrapping()
                .padding(8)
                .frame(maxWidth: .infinity, minHeight: 64)
                .background(RoundedRectangle(cornerRadius: 16).fill(selected == option.id ? Palette.primary : Palette.surfaceVariant))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(selected == option.id ? Palette.secondary : .clear, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .disabled(!isOpen)
        // VoiceOver says which name is chosen, as the colours show it.
        .accessibilityAddTraits(selected == option.id ? .isSelected : [])
        .accessibilityIdentifier("vote_\(option.id)")
    }
}

/// How far the game is: the round on screen, and how many it plays (nil when it plays every photo).
struct RoundProgress: Equatable {
    let number: Int
    var total: Int?
}

/// Above a round and its result: how far the game is, and the way out (issue #235): the host ends the
/// game for everyone, a guest leaves it. Both are asked to confirm.
struct RoundHeader: View {
    let progress: RoundProgress
    let isHost: Bool
    let onLeave: () -> Void
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        // Side by side, or one under the other at the largest text sizes.
        let row = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout())
        row {
            Group {
                if let total = progress.total {
                    Text("Round \(progress.number) of \(total)")
                } else {
                    Text("Round \(progress.number)")
                }
            }
            .foregroundStyle(Palette.textSecondary)
            .wrapping()
            Spacer(minLength: 0)
            let label: LocalizedStringKey = isHost ? "End game" : "Leave"
            Button(label, action: onLeave).buttonStyle(TextButtonStyle())
                .accessibilityIdentifier(isHost ? "end_game" : "leave")
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
    }
}

/// Whole seconds left until `deadlineMs`, never negative.
func secondsUntil(deadlineMs: Int64, now: Date) -> Int {
    max(0, Int((deadlineMs - Int64(now.timeIntervalSince1970 * 1000)) / 1000))
}

/// The round's photo, or a placeholder while it is on its way (`uri` nil) or unreadable. Decoded
/// at screen size, never at full size. While not `visible`, the placeholder stays though the photo is
/// decoded, ready to show at once.
struct RoundPhotoView: View {
    let uri: String?
    let label: LocalizedStringKey
    var visible = true
    @State var image: UIImage?
    @Environment(\.drawnAsImage) var drawnAsImage

    var body: some View {
        // The card sets the size; the photo fills it as an overlay, so a photo of another shape is
        // cropped instead of pushing the card past the screen's edges.
        RoundedRectangle(cornerRadius: 24).fill(Palette.surfaceVariant)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay {
                // Drawn into an image, the view has no time to load: it decodes at once.
                if visible, let image = image ?? (drawnAsImage ? Self.decode(uri) : nil) {
                    Image(uiImage: image).resizable().scaledToFill().accessibilityLabel(label)
                } else {
                    Text("Loading photo…").font(.subheadline)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 24))
        .task(id: uri) { image = await Self.load(uri) }
    }

    /// The longest side a round photo is decoded at: enough for a phone screen.
    nonisolated static let maxSide = 2048

    static func load(_ uri: String?) async -> UIImage? {
        await Task.detached(priority: .userInitiated) { Self.decode(uri) }.value
    }

    nonisolated static func decode(_ uri: String?) -> UIImage? {
        guard let uri, let url = URL(string: uri), url.isFileURL,
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxSide,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map { UIImage(cgImage: $0) }
    }
}
