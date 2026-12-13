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

/// The page chrome of every screen: the app gradient, with the content inside the safe area.
struct ScreenBackground<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        ZStack {
            LinearGradient(colors: [Palette.surface, Palette.background], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
            content.padding(24)
        }
        .foregroundStyle(Palette.text)
        // Plain buttons in the accent, as Android's text buttons, instead of the system blue.
        .tint(Palette.secondary)
    }
}

/// The big rounded buttons of the game: filled for the main action, outlined for the other. Both
/// turn grey once disabled, still readable.
struct GameButtonStyle: ButtonStyle {
    var filled = true
    @Environment(\.isEnabled) var isEnabled

    private var textColor: Color {
        if !isEnabled { return Palette.textSecondary }
        return filled ? Palette.text : Palette.secondary
    }

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline.bold())
            .frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(textColor)
            .background(
                Capsule().fill(filled ? (isEnabled ? Palette.primary : Palette.surfaceDisabled) : Color.clear)
            )
            // The outline takes the colour of the text: two colours only, far apart.
            .overlay(Capsule().stroke(filled ? Color.clear : textColor, lineWidth: 2))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// A row of the lobby and score lists: a rounded card with a leading and a trailing text.
struct CardRow<Trailing: View>: View {
    let title: String
    var highlighted = false
    @ViewBuilder var trailing: Trailing

    var body: some View {
        HStack {
            Text(title).font(highlighted ? .title3.bold() : .title3)
            Spacer()
            trailing
        }
        .padding(.horizontal, 20)
        .frame(minHeight: 64)
        .background(RoundedRectangle(cornerRadius: 16).fill(highlighted ? Palette.primary : Palette.surfaceVariant))
    }
}

/// True while a screen is drawn into an image (`ImageRenderer`, in the screenshot tests).
/// `ImageRenderer` draws no view that UIKit backs: text fields, menus and scroll views come out as
/// placeholders, so the screens show plain stand-ins for them instead.
private struct DrawnAsImageKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var drawnAsImage: Bool {
        get { self[DrawnAsImageKey.self] }
        set { self[DrawnAsImageKey.self] = newValue }
    }
}

/// A scroll view, or its content from the top when the screen is drawn into an image.
struct Scrolling<Content: View>: View {
    @Environment(\.drawnAsImage) var drawnAsImage
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        if drawnAsImage {
            VStack(spacing: 0) { content }.frame(maxHeight: .infinity, alignment: .top)
        } else {
            ScrollView { content }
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
