import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Screen {
    ConnectCard,
    Login,
    ForceChangePin,
    FeatureMenu,
    ViewInfo,
    PayMonthlyTicket,
    TopUpZaloPay,
    UserUpdatePin,
    CardHistory
}

class Navigator {
    var currentScreen by mutableStateOf(Screen.ConnectCard)
        private set

    fun navigateTo(screen: Screen) {
        currentScreen = screen
    }
}
