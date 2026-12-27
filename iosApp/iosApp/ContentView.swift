import SwiftUI
import Shared

struct ContentView: View {
    private let greeting = GreetingKt.applicationGreeting()

    var body: some View {
        Text(greeting)
    }
}
