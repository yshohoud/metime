#if DEBUG
import Foundation
import Nuke

/// Debug builds only (feature 002 research.md R12): serves `metime-sample://<name>` from the bundled
/// sample pictures, so the sample library never touches the network. Everything else goes to the
/// real loader. Release builds don't contain this type or the pictures.
final class SamplePictureLoader: DataLoading, @unchecked Sendable {
    private let base: DataLoading

    init(wrapping base: DataLoading) { self.base = base }

    func loadData(
        with request: URLRequest,
        didReceiveData: @escaping @Sendable (Data, URLResponse) -> Void,
        completion: @escaping @Sendable (Error?) -> Void
    ) -> any Cancellable {
        guard let url = request.url, url.scheme == "metime-sample" else {
            return base.loadData(with: request, didReceiveData: didReceiveData, completion: completion)
        }
        let name = url.host() ?? ""
        guard name.wholeMatch(of: /p[0-9]{2}/) != nil,
              let file = Bundle.main.url(forResource: name, withExtension: "jpg", subdirectory: "sample-pictures"),
              let data = try? Data(contentsOf: file) else {
            completion(URLError(.fileDoesNotExist))
            return Done()
        }
        didReceiveData(data, URLResponse(url: url, mimeType: "image/jpeg", expectedContentLength: data.count, textEncodingName: nil))
        completion(nil)
        return Done()
    }

    private struct Done: Cancellable {
        func cancel() {}
    }
}
#endif
