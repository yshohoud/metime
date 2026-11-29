import os
import SwiftUI

/// Version, privacy policy, licences and support (T084, FR-016 About).
struct AboutSection: View {
    var body: some View {
        Section {
            LabeledContent(String(localized: "Version"), value: AboutSection.version)
                .accessibilityIdentifier("row_version")
            if let url = URL(string: Tokens.Links.privacyPolicy) {
                Link(String(localized: "Privacy policy"), destination: url)
                    .accessibilityIdentifier("row_privacy_policy")
            }
            NavigationLink(String(localized: "Open-source licenses")) { LicensesView() }
                .accessibilityIdentifier("row_licenses")
            if let url = URL(string: Tokens.Links.support) {
                Link(String(localized: "Contact support"), destination: url)
                    .accessibilityIdentifier("row_support")
            }
        } header: { SectionHeader(String(localized: "About")) }
    }

    static var version: String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(short) (\(build))"
    }
}

/// One open-source component and its licence, from the licences.json bundled at build time.
struct License: Decodable, Identifiable, Hashable {
    let name: String
    let version: String
    let license: String
    let text: String
    var id: String { name + version }
}

/// The open-source licences, generated at build time (scripts/ios-licenses.py).
struct LicensesView: View {
    @State private var licenses: [License] = []
    @State private var failed = false
    private static let log = Logger(subsystem: "com.shohoud.metime", category: "about")

    var body: some View {
        List {
            if failed {
                Text(String(localized: "The license list couldn’t be loaded."))
            }
            ForEach(licenses) { item in
                NavigationLink {
                    ScrollView {
                        Text(item.text)
                            .font(.footnote.monospaced())
                            .padding()
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .navigationTitle(item.name)
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.name)
                        Text("\(item.version) · \(item.license)").font(.footnote).foregroundStyle(.readableSecondary)
                    }
                }
            }
        }
        .navigationTitle(String(localized: "Open-source licenses"))
        .accessibilityIdentifier("screen_licenses")
        .task { load() }
    }

    private func load() {
        guard let url = Bundle.main.url(forResource: "licenses", withExtension: "json") else {
            Self.log.error("licenses.json is missing from the bundle")
            failed = true
            return
        }
        do {
            licenses = try JSONDecoder().decode([License].self, from: Data(contentsOf: url))
        } catch let error as DecodingError {
            Self.log.error("licenses.json couldn't be read: \(String(describing: error), privacy: .public)")
            failed = true
        } catch {
            Self.log.error("licenses.json couldn't be read: \(String(describing: type(of: error)), privacy: .public)")
            failed = true
        }
    }
}
