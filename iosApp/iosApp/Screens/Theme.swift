import SwiftUI

/// The app's single dark look, the same palette as Android (the prototype's, tag legacy-v0), made
/// readable for issue #52: every text reaches 4.5:1 on what it is drawn on, every outline and
/// control 3:1. Android's PaletteContrastTest checks the ratios, and that these values are its own.
enum Palette {
    /// Fills only, under white text (5.1:1): the main buttons, the chosen vote, the winner's score.
    static let primary = Color(red: 0x5E / 255, green: 0x5C / 255, blue: 0xE6 / 255)
    /// The accent, for text, outlines and controls: at least 4.9:1 on every background of the app.
    static let secondary = Color(red: 0xA6 / 255, green: 0xA5 / 255, blue: 0xF6 / 255)
    static let background = Color(red: 0x13 / 255, green: 0x13 / 255, blue: 0x1D / 255)
    static let surface = Color(red: 0x1E / 255, green: 0x1E / 255, blue: 0x2C / 255)
    static let surfaceVariant = Color(red: 0x2C / 255, green: 0x2C / 255, blue: 0x3E / 255)
    static let surfaceDisabled = Color(red: 0x3A / 255, green: 0x3A / 255, blue: 0x4C / 255)
    static let text = Color.white
    /// Second-rank text, and what is disabled: at least 4.7:1, even on `surfaceDisabled`.
    static let textSecondary = Color(red: 0xA8 / 255, green: 0xA8 / 255, blue: 0xB9 / 255)
    static let error = Color(red: 0xFF / 255, green: 0x6B / 255, blue: 0x6B / 255)
}

/// The page chrome of every screen: the app's background, with the content inside the safe area.
///
/// Plain, where Android draws a faint gradient: drawn on a screen, the gradient is dithered into
/// near shades, and the accessibility audit then read the contrast of texts wrong, failing white
/// texts at 16:1 whose frame held two shades of it more than the text's white. On a plain
/// background, the same texts pass (issue #52).
struct ScreenBackground<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        ZStack {
            Palette.background.ignoresSafeArea()
            content.padding(24)
        }
        .foregroundStyle(Palette.text)
        // Plain buttons in the accent, as Android's text buttons, instead of the system blue.
        .tint(Palette.secondary)
    }
}

/// The big rounded buttons of the game: filled for the main action, outlined for the other. Both
/// turn into the same grey fill once disabled, still readable (4.7:1).
struct GameButtonStyle: ButtonStyle {
    var filled = true
    @Environment(\.isEnabled) var isEnabled

    private var textColor: Color {
        if !isEnabled { return Palette.textSecondary }
        return filled ? Palette.text : Palette.secondary
    }

    private var fill: Color {
        if !isEnabled { return Palette.surfaceDisabled }
        return filled ? Palette.primary : Color.clear
    }

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline.bold())
            .multilineTextAlignment(.center)
            .wrapping()
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(textColor)
            .background(Capsule().fill(fill))
            // The outline takes the colour of the text: two colours only, far apart.
            .overlay(Capsule().stroke(filled || !isEnabled ? Color.clear : textColor, lineWidth: 2))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// The plain text buttons, as Android's: the accent, or the grey of second-rank text once disabled
/// (4.7:1), where the system's own grey would be too faint for the accessibility audit.
struct TextButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .foregroundStyle(isEnabled ? Palette.secondary : Palette.textSecondary)
            .wrapping()
            .frame(minHeight: 44)
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// A row of the lobby and score lists: a rounded card with a leading and a trailing text.
struct CardRow<Trailing: View>: View {
    let title: String
    var highlighted = false
    @ViewBuilder var trailing: Trailing
    @Environment(\.dynamicTypeSize) var typeSize

    var body: some View {
        // Side by side, or one under the other at the largest text sizes.
        let row = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout())
        row {
            Text(title).font(highlighted ? .title3.bold() : .title3).wrapping()
            if !typeSize.isAccessibilitySize {
                Spacer(minLength: 0)
            }
            trailing.wrapping()
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16).fill(highlighted ? Palette.primary : Palette.surfaceVariant))
    }
}

/// True while a screen is drawn into an image (`ImageRenderer`, in the screenshot tests).
/// `ImageRenderer` draws no view that UIKit backs: text fields, menus and scroll views come out as
/// placeholders, so the screens show plain stand-ins for them instead (see `Page`).
private struct DrawnAsImageKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var drawnAsImage: Bool {
        get { self[DrawnAsImageKey.self] }
        set { self[DrawnAsImageKey.self] = newValue }
    }
}

/// A screen's content, on a page that scrolls once the player's text size makes it taller than the
/// screen, so that no text is ever cut short (issue #52). At the usual sizes the content gets the
/// page's whole height: its spacers and flexible views place it as on a fixed screen. Drawn into an
/// image, where no scroll view can be drawn, the page shows its top.
struct Page<Content: View>: View {
    @Environment(\.drawnAsImage) var drawnAsImage
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        GeometryReader { proxy in
            let page = AtLeastHeight(proxy.size.height) { content.frame(maxWidth: .infinity) }
            if drawnAsImage {
                page.frame(width: proxy.size.width, height: proxy.size.height, alignment: .top).clipped()
            } else {
                ScrollView { page }.bouncingOnlyWhenTooTall()
            }
        }
    }
}

/// Gives its content `minimum` of height, or the content's own height when that is more: a page
/// that fills the screen, and grows past it rather than squeezing its text.
struct AtLeastHeight: Layout {
    let minimum: CGFloat

    init(_ minimum: CGFloat) {
        self.minimum = minimum
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let own = subviews.map { $0.sizeThatFits(ProposedViewSize(width: proposal.width, height: nil)) }
        let width = proposal.width ?? own.map(\.width).max() ?? 0
        return CGSize(width: width, height: max(minimum, own.map(\.height).max() ?? 0))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for subview in subviews {
            // Taller than the screen: the content at its own height, where every text has all its
            // lines. A stack given an exact height shares it out, and can cut a text to one line.
            let own = subview.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil)).height
            let height: CGFloat? = own >= bounds.height ? nil : bounds.height
            subview.place(at: bounds.origin, proposal: ProposedViewSize(width: bounds.width, height: height))
        }
    }
}

extension View {
    /// Keeps a text whole: all the lines it needs at the player's text size. Without it, a stack
    /// that shares out its height can give a text less than it needs and cut it short (issue #52).
    func wrapping() -> some View {
        fixedSize(horizontal: false, vertical: true)
    }
}

extension View {
    /// A scroll view that holds still while its content fits, where iOS allows it (16.4 and later).
    @ViewBuilder
    func bouncingOnlyWhenTooTall() -> some View {
        if #available(iOS 16.4, *) {
            scrollBounceBehavior(.basedOnSize)
        } else {
            self
        }
    }
}

/// The game's big bold titles, at sizes of their own (Android's, in sp) that still follow the
/// player's text size (Dynamic Type): the accessibility audit of issue #86 asks for it.
struct BigTitle: ViewModifier {
    @ScaledMetric var size: CGFloat

    init(size: CGFloat) {
        _size = ScaledMetric(wrappedValue: size, relativeTo: .largeTitle)
    }

    func body(content: Content) -> some View {
        content.font(.system(size: size, weight: .bold))
    }
}

extension View {
    /// A bold title of `size` points at the default text size, larger or smaller with the player's.
    func bigTitle(size: CGFloat) -> some View {
        modifier(BigTitle(size: size))
    }
}
