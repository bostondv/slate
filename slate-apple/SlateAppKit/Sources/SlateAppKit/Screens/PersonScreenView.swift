import SwiftUI

public struct PersonScreenView: View {
    public let name: String

    @Environment(SlateStore.self) private var store
    @Environment(\.touchFormFactor) private var formFactor

    @State private var credits: [SwiftMediaItem] = []
    @State private var isLoading = true

    public init(name: String) {
        self.name = name
    }

    private var movies: [SwiftMediaItem] {
        credits.filter { $0.mediaType == .movie }
    }

    private var series: [SwiftMediaItem] {
        credits.filter { $0.mediaType == .series }
    }

    private var countsSummary: String {
        var parts: [String] = []
        if !movies.isEmpty {
            let count = BrowseFormatHelpers.formatCount(movies.count)
            parts.append("\(count) \(movies.count == 1 ? "movie" : "movies")")
        }
        if !series.isEmpty {
            let count = BrowseFormatHelpers.formatCount(series.count)
            parts.append("\(count) series")
        }
        return parts.joined(separator: " · ")
    }

    public var body: some View {
        let edge = touchEdge(for: formFactor)

        VStack(spacing: 0) {
            HStack {
                TouchIconButton(
                    systemImage: "chevron.left",
                    accessibilityLabel: "Back",
                    action: { store.popDetail() }
                )
                Spacer()
            }
            .padding(.horizontal, SlateSpace.s8)

            if isLoading {
                VStack {
                    SlateSpinner(size: 36)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(alignment: .leading, spacing: SlateSpace.s16) {
                        HStack(alignment: .bottom, spacing: SlateSpace.s16) {
                            PersonPortraitView(
                                name: name,
                                photoURL: nil,
                                width: 96,
                                height: 144
                            )

                            VStack(alignment: .leading, spacing: SlateSpace.s4) {
                                Text(name.uppercased())
                                    .font(SlateFont.pageTitle)
                                    .foregroundStyle(SlateColors.inkPrimary)
                                    .lineLimit(3)
                                    .accessibilityAddTraits(.isHeader)

                                if !countsSummary.isEmpty {
                                    Text(countsSummary)
                                        .font(SlateFont.meta)
                                        .foregroundStyle(SlateColors.inkSecondary)
                                }
                            }

                            Spacer(minLength: 0)
                        }
                        .padding(.horizontal, edge)
                        .padding(.top, SlateSpace.s8)

                        if movies.isEmpty && series.isEmpty {
                            TouchEmptyState(
                                title: "Nothing else here",
                                message: "Your playlist has no synced credits for \(name).",
                                actionTitle: "Back",
                                onAction: { store.popDetail() }
                            )
                        } else {
                            if !movies.isEmpty {
                                creditShelf(title: "Movies", accent: SlateColors.accentMovie, items: movies, tag: "MOVIE")
                            }
                            if !series.isEmpty {
                                creditShelf(title: "Series", accent: SlateColors.accentSeries, items: series, tag: "SERIES")
                            }
                        }
                    }
                    .padding(.bottom, SlateSpace.s32)
                }
            }
        }
        .background(SlateColors.canvas.ignoresSafeArea())
        .task(id: name) {
            isLoading = true
            credits = await store.getPersonCredits(personName: name)
            isLoading = false
        }
    }

    private func creditShelf(title: String, accent: Color, items: [SwiftMediaItem], tag: String) -> some View {
        let edge = touchEdge(for: formFactor)
        let posterWidth = touchPosterWidth(for: formFactor)

        return VStack(alignment: .leading, spacing: 0) {
            TouchSectionHeader(
                title: title,
                accent: accent,
                tag: tag,
                trailing: BrowseFormatHelpers.formatCount(items.count)
            )

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: SlateSpace.s12) {
                    ForEach(items) { item in
                        TouchPosterCard(
                            title: item.title,
                            posterURL: item.posterURL,
                            width: posterWidth,
                            downloadBadge: BrowseDownloadHelpers.badge(for: store.downloads, itemKey: item.itemKey),
                            caption: item.title,
                            subcaption: item.year > 0 ? String(item.year) : nil,
                            onTap: {
                                store.pushDetail(.item(itemKey: item.itemKey))
                            }
                        )
                    }
                }
                .padding(.horizontal, edge)
                .padding(.vertical, SlateSpace.s4)
            }
        }
    }
}
