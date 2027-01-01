import SwiftUI

/// Root container view hosted by `SlateApp`.
///
/// Layer stack (bottom to top):
/// 1. Adaptive shell (`TouchShell`: phone bottom tabs / tablet left rail) + `NavigationStack`
/// 2. Full-screen overlays (`profiles`, `setup`, `linkDevice`, `premium`, `pinPad`, `kidsLiveEditor`)
/// 3. Full-screen player (`PlayerContainerView`) above everything
/// 4. Transient toast banner (`bottom 88pt` clear of phone tabs)
public struct SlateRootView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var store: SlateStore

    public init(store: SlateStore? = nil) {
        SlateFonts.registerFonts()
        self._store = State(initialValue: store ?? SlateStore())
    }

    public var body: some View {
        GeometryReader { proxy in
            let formFactor = TouchFormFactor.resolve(width: proxy.size.width, height: proxy.size.height)

            ZStack {
                SlateColors.canvas.ignoresSafeArea()

                if store.isBootstrapping {
                    VStack(spacing: SlateSpace.s16) {
                        SlateSpinner(size: 44)
                        SlateWordmark(width: 72, height: 22, color: SlateColors.inkPrimary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    shellLayer(formFactor: formFactor)
                        .accessibilityHidden(store.activeOverlay != nil || store.activePlayback != nil)
                }

                if let overlay = store.activeOverlay {
                    TouchFullScreenLayer {
                        overlayView(for: overlay)
                    }
                    .accessibilityHidden(store.activePlayback != nil)
                }

                if let playback = store.activePlayback {
                    TouchFullScreenLayer {
                        PlayerContainerView(request: playback)
                    }
                    .ignoresSafeArea()
                }

                if let message = store.toastMessage, !message.isEmpty {
                    VStack {
                        Spacer()
                        TouchToastBanner(
                            message: message,
                            isError: store.toastIsError,
                            onDismiss: { store.dismissToast() }
                        )
                        .padding(.horizontal, touchEdge(for: formFactor))
                        .padding(.bottom, formFactor.isTablet ? SlateSpace.s24 : 88)
                    }
                    .transition(.opacity)
                    .zIndex(100)
                }
            }
            .environment(\.touchFormFactor, formFactor)
            .environment(store)
        }
        .preferredColorScheme(.dark)
        .sheet(
            isPresented: Binding(
                get: { store.drive.connectStep != nil },
                set: { if !$0 { store.drive.closeConnect() } }
            )
        ) {
            DriveConnectScreenView()
                .environment(store)
                .presentationBackground(SlateColors.rail)
        }
        .task {
            if !store.hasCompletedInitialLoad {
                await store.bootstrap()
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            if newPhase == .active, store.hasCompletedInitialLoad {
                Task { await store.onForeground() }
            }
        }
    }

    @ViewBuilder
    private func shellLayer(formFactor: TouchFormFactor) -> some View {
        TouchShell(
            selected: store.selectedTab,
            onSelect: { store.selectTab($0) },
            profile: store.activeProfile,
            onProfile: { store.activeOverlay = .profiles },
            onSettings: { store.openSettings() }
        ) {
            NavigationStack(path: $store.navigationPath) {
                destinationView(for: store.selectedTab)
                    .toolbar(.hidden, for: .navigationBar)
                    .background(SlateColors.canvas.ignoresSafeArea())
                    .navigationDestination(for: DetailRoute.self) { route in
                        switch route {
                        case .item(let itemKey):
                            DetailScreenView(itemKey: itemKey)
                                .toolbar(.hidden, for: .navigationBar)
                        case .person(let name):
                            PersonScreenView(name: name)
                                .toolbar(.hidden, for: .navigationBar)
                        }
                    }
            }
        }
    }

    @ViewBuilder
    private func destinationView(for destination: SlateDestination) -> some View {
        switch destination {
        case .home:
            HomeScreenView()
        case .liveTv:
            LiveTvScreenView()
        case .movies:
            CatalogScreenView(mediaType: .movie)
        case .series:
            CatalogScreenView(mediaType: .series)
        case .library:
            LibraryScreenView()
        case .search:
            SearchScreenView()
        case .settings:
            SettingsScreenView()
        }
    }

    @ViewBuilder
    private func overlayView(for overlay: OverlayRoute) -> some View {
        switch overlay {
        case .profiles:
            ProfilesScreenView()
        case .setup(let isAddingSource):
            SetupScreenView(isAddingSource: isAddingSource)
        case .linkDevice:
            LinkDeviceScreenView()
        case .premium:
            PremiumScreenView()
        case .pinPad(let profile):
            PinPadScreenView(profile: profile)
        case .kidsLiveEditor(let profile):
            KidsLiveEditorScreenView(profile: profile)
        }
    }
}
