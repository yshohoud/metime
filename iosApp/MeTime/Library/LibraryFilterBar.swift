@preconcurrency import MeTimeCore
import SwiftUI

/// The Library's filters (feature 002, FR-020): Status, Type and Length above the cards, each a menu
/// that stays open while several are chosen, and Clear while any is on.
struct LibraryFilterBar: View {
    let filter: LibraryFilter
    let onChange: (LibraryFilter) -> Void

    var body: some View {
        ScrollView(.horizontal) {
            HStack(spacing: Tokens.Spacing.s) {
                FilterMenu(
                    name: String(localized: "Status"),
                    identifier: "filter_status",
                    options: LibraryStatusFilter.allCases.map { status in
                        FilterOption(label: status.label, chosen: filter.statuses.contains(status)) {
                            onChange(filter.toggling(status: status))
                        }
                    }
                )
                FilterMenu(
                    name: String(localized: "Type"),
                    identifier: "filter_type",
                    options: LibraryTypeFilter.allCases.map { type in
                        FilterOption(label: type.label, chosen: filter.types.contains(type)) {
                            onChange(filter.toggling(type: type))
                        }
                    }
                )
                FilterMenu(
                    name: String(localized: "Length"),
                    identifier: "filter_length",
                    options: LibraryLengthFilter.allCases.map { length in
                        FilterOption(label: length.label, chosen: filter.lengths.contains(length)) {
                            onChange(filter.toggling(length: length))
                        }
                    }
                )
                if filter.isActive {
                    Button(String(localized: "Clear")) { onChange(LibraryFilter.companion.NONE) }
                        .frame(minHeight: 44)
                        .accessibilityLabel(String(localized: "Clear filters"))
                        .accessibilityIdentifier("filter_clear")
                }
            }
            .padding(.horizontal, Tokens.Spacing.m)
        }
        .scrollIndicators(.hidden)
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("library_filters")
    }
}

private struct FilterOption {
    let label: String
    let chosen: Bool
    let toggle: () -> Void
}

/// One group: its button says what's chosen, and its menu ticks each choice.
private struct FilterMenu: View {
    @Environment(\.palette) private var palette
    let name: String
    let identifier: String
    let options: [FilterOption]

    private var chosen: [String] { options.filter(\.chosen).map(\.label) }

    private var label: String {
        switch chosen.count {
        case 0: name
        case 1: chosen[0]
        default: String(localized: "\(name) (\(chosen.count))")
        }
    }

    var body: some View {
        Menu {
            ForEach(options, id: \.label) { option in
                Toggle(option.label, isOn: Binding(get: { option.chosen }, set: { _ in option.toggle() }))
            }
        } label: {
            HStack(spacing: Tokens.Spacing.xs) {
                Text(label)
                Image(systemName: "chevron.down").imageScale(.small).accessibilityHidden(true)
            }
            .font(.subheadline)
            .foregroundStyle(chosen.isEmpty ? Color.primary : palette.onContainer)
            .padding(.horizontal, Tokens.Spacing.m)
            .padding(.vertical, Tokens.Spacing.xs)
            .background(chosen.isEmpty ? Color(.secondarySystemBackground) : palette.container, in: .capsule)
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .menuActionDismissBehavior(.disabled)
        // The group as well as what's chosen in it: "Status, Finished".
        .accessibilityLabel(([name] + chosen).joined(separator: ", "))
        .accessibilityIdentifier(identifier)
    }
}

/// The filters keep nothing: say so, and offer to clear them.
struct NoFilterMatches: View {
    let onClear: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: Tokens.Spacing.m) {
                Text(String(localized: "Nothing matches these filters"))
                    .font(.title2.weight(.semibold))
                Button(String(localized: "Clear filters"), action: onClear)
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("button_clear_filters")
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: Tokens.Layout.readableWidth)
            .padding(.horizontal, Tokens.Spacing.l)
            .padding(.vertical, Tokens.Spacing.xxl)
            .frame(maxWidth: .infinity)
        }
        .accessibilityIdentifier("library_no_matches")
    }
}

private extension LibraryStatusFilter {
    var label: String {
        switch self {
        case .notStarted: String(localized: "Not started")
        case .inProgress: String(localized: "In progress")
        case .finished: String(localized: "Finished")
        }
    }
}

private extension LibraryTypeFilter {
    var label: String {
        switch self {
        case .video: String(localized: "Video")
        case .audio: String(localized: "Audio")
        case .article: String(localized: "Article")
        }
    }
}

private extension LibraryLengthFilter {
    var label: String {
        switch self {
        case .under10Min: String(localized: "Under 10 min")
        case .from10To30Min: String(localized: "10–30 min")
        case .from30To60Min: String(localized: "30–60 min")
        case .from60Min: String(localized: "60 min or more")
        }
    }
}
