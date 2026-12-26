import Shared
import SwiftUI
import UIKit

/// Reporting a bug (issue #53), as on Android: the player says what they were doing and what
/// happened, reads the exact text that would leave the phone, then sends it.
struct BugReportView: View {
    let state: BugReportUiState
    var onCategory: (ReportCategory) -> Void = { _ in }
    /// Gives what is kept of the text: past a length, the end is not.
    var onDescribe: (String) -> String = { $0 }
    var onCheck: () -> Void = {}
    var onBackToWriting: () -> Void = {}
    var onSend: () -> Void = {}
    let onClose: () -> Void

    var body: some View {
        ScreenBackground {
            if state.step == .writing {
                ReportWriting(state: state, onCategory: onCategory, onDescribe: onDescribe, onCheck: onCheck, onBack: onClose)
            } else if state.step == .checking {
                ReportChecking(payload: state.payload ?? "", onBack: onBackToWriting, onSend: onSend)
            } else if state.step == .sending {
                ReportOutcome(text: String(localized: "Sending your report…"), onDone: nil)
            } else if state.step == .sent {
                ReportOutcome(text: String(localized: "Thank you! Your report was sent."), onDone: onClose)
            } else if state.step == .kept {
                ReportOutcome(
                    text: String(localized: "Your report could not be sent for now. RandomPic will send it the next time you open the app with internet."),
                    onDone: onClose
                )
            } else {
                ReportOutcome(text: String(localized: "Your report could not be sent."), onDone: onClose)
            }
        }
    }
}

private struct ReportWriting: View {
    let state: BugReportUiState
    let onCategory: (ReportCategory) -> Void
    let onDescribe: (String) -> String
    let onCheck: () -> Void
    let onBack: () -> Void
    /// Updated at once, where `state` comes a moment later: fast typing would lose letters.
    @State private var text: String
    @Environment(\.drawnAsImage) private var drawnAsImage

    init(
        state: BugReportUiState, onCategory: @escaping (ReportCategory) -> Void, onDescribe: @escaping (String) -> String,
        onCheck: @escaping () -> Void, onBack: @escaping () -> Void
    ) {
        self.state = state
        self.onCategory = onCategory
        self.onDescribe = onDescribe
        self.onCheck = onCheck
        self.onBack = onBack
        _text = State(initialValue: state.writtenText)
    }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 8) {
                BackButton(identifier: "report_back", action: onBack)
                Text("Report a bug").font(.title2.bold()).wrapping().accessibilityAddTraits(.isHeader)
                SectionTitle(text: Text("What were you doing?"))
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(Self.categories, id: \.0) { category, label in
                        ChoiceRow(label: label, control: .radio(state.category == category)) { onCategory(category) }
                            .accessibilityIdentifier("report_\(category.name.lowercased())")
                    }
                }
                SectionTitle(text: Text("What happened?"))
                field
                    .frame(maxWidth: .infinity, alignment: .topLeading)
                    .padding(16)
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.textSecondary, lineWidth: 1))
                Text("The developer will read this text. Leave out names and personal details.")
                    .font(.footnote).foregroundStyle(Palette.textSecondary).wrapping()
                Button("SEE WHAT WILL BE SENT", action: onCheck)
                    .buttonStyle(GameButtonStyle())
                    .disabled(!state.canCheck)
                    .accessibilityIdentifier("check_report")
                    .padding(.top, 8)
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively)
    }

    @ViewBuilder
    private var field: some View {
        if drawnAsImage {
            Text(verbatim: text).wrapping().frame(minHeight: 88, alignment: .topLeading)
        } else {
            TextField("", text: $text, axis: .vertical)
                .lineLimit(4...12)
                .onChange(of: text) { typed in
                    let kept = onDescribe(typed)
                    if kept != typed { text = kept }
                }
                .accessibilityLabel(Text("What happened?"))
                .accessibilityIdentifier("report_description")
        }
    }

    private static let categories: [(ReportCategory, String)] = [
        (.hosting, String(localized: "Hosting a game")),
        (.joining, String(localized: "Joining a game")),
        (.importing, String(localized: "Bringing my photos")),
        (.voting, String(localized: "Voting")),
        (.reveal, String(localized: "Seeing whose photo it was")),
        (.other, String(localized: "Something else")),
    ]
}

/// All of `payload`, as it would be sent; the button stays in reach, however long the text is.
private struct ReportChecking: View {
    let payload: String
    let onBack: () -> Void
    let onSend: () -> Void

    var body: some View {
        VStack(spacing: 16) {
            Page {
                VStack(alignment: .leading, spacing: 0) {
                    BackButton(identifier: "report_back", action: onBack)
                    Text("What will be sent").font(.title2.bold()).wrapping().accessibilityAddTraits(.isHeader)
                    Text("This is the whole message, word for word. The app never adds a photo, a file name or a player’s name.")
                        .wrapping()
                        .padding(.vertical, 16)
                    // One text per field and per event: a single one could be too tall to be drawn.
                    ForEach(Array(ReportBlocksKt.reportBlocks(payload: payload).enumerated()), id: \.offset) { _, block in
                        Text(verbatim: block).font(.system(.footnote, design: .monospaced)).wrapping()
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            Button("SEND", action: onSend).buttonStyle(GameButtonStyle()).accessibilityIdentifier("send_report")
        }
    }
}

/// What became of the report; nothing to tap while it is on its way (`onDone` nil).
private struct ReportOutcome: View {
    let text: String
    let onDone: (() -> Void)?

    var body: some View {
        Page {
            VStack(spacing: 24) {
                Spacer()
                if onDone == nil { ProgressView().tint(Palette.secondary) }
                Text(text).font(.title3).multilineTextAlignment(.center).wrapping()
                    .accessibilityIdentifier("report_outcome")
                if let onDone {
                    Button(action: onDone) {
                        Text("Done").font(.headline).frame(minWidth: 44)
                    }
                    .buttonStyle(TextButtonStyle())
                    .accessibilityIdentifier("report_done")
                }
                Spacer()
            }
        }
        // VoiceOver says it when it comes: the player tapped nothing to get here.
        .onAppear { UIAccessibility.post(notification: .announcement, argument: text) }
    }
}
