import SwiftUI

/// A phone found nearby, as the start screen lists it.
struct HostLine: Identifiable, Equatable {
    let id: String
    let name: String
}

/// The first screen: the player's name, then host or join. While joining, it lists the hosts found
/// nearby, or says it is waiting for the host once one is chosen.
struct StartView<Extra: View>: View {
    let displayName: String
    let discovering: Bool
    let connecting: Bool
    let hosts: [HostLine]
    let onNameChanged: (String) -> Void
    let onHost: () -> Void
    let onJoin: () -> Void
    let onCancelJoin: () -> Void
    let onHostSelected: (String) -> Void
    /// Opens the open source licenses (issue #142).
    let onLicenses: () -> Void
    /// Opens the bug report (issue #53); nil in an app that cannot send one.
    let onReport: (() -> Void)?
    /// Under the buttons: the debug build's simulated game (issue #19).
    @ViewBuilder var extra: Extra

    @State private var name: String
    @Environment(\.drawnAsImage) private var drawnAsImage

    init(
        displayName: String, discovering: Bool, connecting: Bool, hosts: [HostLine],
        onNameChanged: @escaping (String) -> Void, onHost: @escaping () -> Void, onJoin: @escaping () -> Void,
        onCancelJoin: @escaping () -> Void, onHostSelected: @escaping (String) -> Void,
        onLicenses: @escaping () -> Void = {},
        onReport: (() -> Void)? = nil,
        @ViewBuilder extra: () -> Extra
    ) {
        self.displayName = displayName
        self.discovering = discovering
        self.connecting = connecting
        self.hosts = hosts
        self.onNameChanged = onNameChanged
        self.onHost = onHost
        self.onJoin = onJoin
        self.onCancelJoin = onCancelJoin
        self.onHostSelected = onHostSelected
        self.onLicenses = onLicenses
        self.onReport = onReport
        self.extra = extra()
        _name = State(initialValue: displayName)
    }

    var body: some View {
        ScreenBackground {
            Page {
                VStack(spacing: 0) {
                    Spacer()
                    // One word: smaller rather than broken in two at the largest text sizes.
                    Text("RandomPic").bigTitle(size: 52).lineLimit(1).minimumScaleFactor(0.5).padding(.bottom, 8)
                    Text("Discover who took that photo!").font(.headline).foregroundStyle(Palette.textSecondary)
                        .multilineTextAlignment(.center)
                        .wrapping()
                        .padding(.bottom, 48)
                    if connecting {
                        ProgressView().tint(Palette.secondary)
                        Text("Connecting to the host…").font(.headline).multilineTextAlignment(.center).wrapping().padding(.top, 16)
                        cancel
                    } else if discovering {
                        searching
                    } else {
                        nameAndButtons
                    }
                    Spacer()
                }
            }
        }
    }

    private var searching: some View {
        VStack(spacing: 16) {
            Text("Looking for nearby games…").font(.headline).multilineTextAlignment(.center).wrapping()
            if hosts.isEmpty {
                ProgressView().tint(Palette.secondary)
            } else {
                ForEach(hosts) { host in
                    Button { onHostSelected(host.id) } label: {
                        CardRow(title: host.name) { EmptyView() }
                    }
                    .buttonStyle(.plain)
                }
            }
            cancel
        }
    }

    /// Stops the search, or gives up the connection under way.
    private var cancel: some View {
        Button("Cancel", action: onCancelJoin).foregroundStyle(Palette.textSecondary).padding(.top, 16)
            .accessibilityIdentifier("cancel_join")
    }

    @ViewBuilder
    private var nameField: some View {
        if drawnAsImage {
            (name.isEmpty ? Text("Your name") : Text(verbatim: name))
                .foregroundStyle(name.isEmpty ? Palette.textSecondary : Palette.text)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            TextField("", text: $name, prompt: Text("Your name").foregroundColor(Palette.textSecondary))
                .textInputAutocapitalization(.words)
                .autocorrectionDisabled()
                .onChange(of: name) { onNameChanged($0) }
        }
    }

    private var nameAndButtons: some View {
        // First launch: no game before the player has chosen a name (audit S9).
        let hasName = !displayName.isEmpty
        return VStack(spacing: 24) {
            VStack(alignment: .leading, spacing: 6) {
                nameField
                    .padding(16)
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.textSecondary, lineWidth: 1))
                    .accessibilityIdentifier("name_field")
                if !hasName {
                    Text("Choose the name the other players will see").font(.footnote).foregroundStyle(Palette.textSecondary)
                        .wrapping()
                }
            }
            .padding(.bottom, 8)
            Button("HOST GAME", action: onHost).buttonStyle(GameButtonStyle()).disabled(!hasName)
                .accessibilityIdentifier("host_game")
            Button("JOIN GAME", action: onJoin).buttonStyle(GameButtonStyle(filled: false)).disabled(!hasName)
                .accessibilityIdentifier("join_game")
            extra
            VStack(spacing: 4) {
                link(Text("Open source licenses"), action: onLicenses).accessibilityIdentifier("licenses")
                if let onReport {
                    link(Text("Report a bug"), action: onReport).accessibilityIdentifier("report_bug")
                }
            }
        }
        .padding(.horizontal, 16)
    }

    /// The frame goes on the label: on the button, it left the text's 19 points to tap, which the
    /// accessibility audit refused.
    private func link(_ text: Text, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            text
                .font(.subheadline)
                .foregroundStyle(Palette.textSecondary)
                .multilineTextAlignment(.center)
                .wrapping()
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
    }
}
