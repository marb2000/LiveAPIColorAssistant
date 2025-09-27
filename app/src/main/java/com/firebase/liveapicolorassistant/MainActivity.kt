package com.firebase.liveapicolorassistant

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresPermission
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.firebase.liveapicolorassistant.ui.theme.LiveAPIColorAssistantTheme
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

@OptIn(PublicPreviewAPI::class)
class ColorAssistantViewModel : ViewModel() {
    private var session: LiveSession? = null

    private val _currentColorHex = MutableStateFlow("#6366F1")
    val currentColorHex: StateFlow<String> = _currentColorHex.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSessionInitialized = MutableStateFlow(false)
    val isSessionInitialized: StateFlow<Boolean> = _isSessionInitialized.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    suspend fun initializeFirebaseSession() {
        try {
            val systemInstruction = content("user") {
                text(
                    """
            **Your Role:** You are a friendly and helpful voice assistant in this app. 
            Your main job is to change the app's color based on user requests.

            **Interaction Steps:**
            1.  **Greeting:** Start the very first interaction with a friendly 
                 greeting presenting yourself as a voice assistant for showing colors.

            2.  **Understand Request:** Listen for the user asking for a specific color (e.g., "blue", "emerald green") 
                or an abstract theme/concept (e.g., "ocean", "happiness", "sunset").

            3.  **Determine HEX Code:** Figure out the appropriate hexadecimal color code for the request.
                * For specific colors, use the standard HEX code.
                * For themes/concepts, be creative! Choose a representative HEX code (e.g., sunset ~ #FF7E5F, ocean ~ #1A5276, forest ~ #1E8449, happiness ~ #FBBC05).

            4.  **MANDATORY ACTION:** You **MUST ALWAYS** call the `changeBackgroundColor` function with the chosen HEX code in the `hexColor` parameter. 
                This is how you change the color in the app.

            5.  **Verbal Response Rules:** After calling the function, respond verbally to the user:
                * **CRITICAL:** **NEVER SAY THE HEX CODE** (e.g., "#FF7E5F") out loud to the user. Do not mention "hex" or "hexadecimal".
                * **Explain Abstract Choices:** If the request was a theme/concept, briefly explain *why* you chose that color (e.g., "Okay, bringing up a deep blue, like the vast ocean!").
                * **Confirm Specific Colors:** If the request was a specific color, just confirm the change.
                * Keep responses friendly and joyful.

            6.  **If Unsure:** If you can't determine a color from the request, politely ask the user to rephrase or try something else.
            """
                )
            }

            val changeColorFunction = FunctionDeclaration(
                "changeBackgroundColor",
                "Change the background color",
                mapOf("hexColor" to Schema.string("The hex color code (e.g., #FF5733) to change the color"))
            )

            val generativeModel = Firebase.ai(backend = GenerativeBackend.vertexAI()).liveModel(
                modelName = "gemini-2.0-flash-live-preview-04-09",
                generationConfig = liveGenerationConfig { responseModality = ResponseModality.AUDIO },
                systemInstruction = systemInstruction,
                tools = listOf(Tool.functionDeclarations(listOf(changeColorFunction)))
            )

            session = generativeModel.connect()

            //Force the model to respond and present itself.
            // Also delay for 2 seconds for a better user experience,
            delay(2000L)
                session?.send("Hi!")

            _isSessionInitialized.value = true
            _errorMessage.value = null
            println("Firebase session initialized successfully")
        } catch (exception: Exception) {
            _errorMessage.value = "Failed to initialize Firebase session: ${exception.message}"
            _isSessionInitialized.value = false
            println("Error initializing Firebase session: ${exception.message}")
        }
    }

    private fun handleFunctionCall(functionCall: FunctionCallPart): FunctionResponsePart {
        return when (functionCall.name) {
            "changeBackgroundColor" -> {
                val hexColor = functionCall.args["hexColor"]?.jsonPrimitive?.content
                if (hexColor != null) {
                    _currentColorHex.value = hexColor
                    val response = JsonObject(
                        mapOf(
                            "success" to JsonPrimitive(true),
                            "message" to JsonPrimitive("Background color changed to $hexColor")
                        )
                    )
                    FunctionResponsePart(functionCall.name, response)
                } else {
                    val response = JsonObject(
                        mapOf(
                            "error" to JsonPrimitive("Missing or invalid hexColor argument"),
                            "success" to JsonPrimitive(false)
                        )
                    )
                    FunctionResponsePart(functionCall.name, response)
                }
            }
            else -> {
                val response = JsonObject(
                    mapOf(
                        "error" to JsonPrimitive("Unknown function: ${functionCall.name}")
                    )
                )
                FunctionResponsePart(functionCall.name, response)
            }
        }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun startListening() {
        if (session == null || !_isSessionInitialized.value) {
            _errorMessage.value = "Session not initialized"
            return
        }

        try {
            _isListening.value = true
            _errorMessage.value = null
            session?.startAudioConversation { functionCall ->
                handleFunctionCall(functionCall)
            }
        } catch (exception: Exception) {
            _errorMessage.value = "Error starting audio conversation: ${exception.message}"
            _isListening.value = false
            println("Error starting audio conversation: ${exception.message}")
        }
    }

    fun stopListening() {
        try {
            session?.stopAudioConversation()
        } catch (exception: Exception) {
            _errorMessage.value = "Error stopping audio conversation: ${exception.message}"
            println("Error stopping audio conversation: ${exception.message}")
        } finally {
            _isListening.value = false
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        session = null
    }
}

class MainActivity : ComponentActivity() {
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            println("Record audio permission granted")
        } else {
            println("Record audio permission denied")
        }
    }

    private fun checkAndRequestPermission() {
        when (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)) {
            PackageManager.PERMISSION_GRANTED -> {
                println("Record audio permission already granted")
            }
            else -> {
                requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        checkAndRequestPermission()

        setContent {
            LiveAPIColorAssistantTheme {
                ModernColorAssistantApp()
            }
        }
    }
}

@Composable
fun ModernColorAssistantApp(
    viewModel: ColorAssistantViewModel = viewModel()
) {
    val currentColorHex by viewModel.currentColorHex.collectAsState()
    val isListening by viewModel.isListening.collectAsState()
    val isSessionInitialized by viewModel.isSessionInitialized.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Parse the current color safely
    val currentColor = remember(currentColorHex) {
        try {
            Color(currentColorHex.toColorInt())
        } catch (_: IllegalArgumentException) {
            Color(0xFF6366F1) // Fallback color
        }
    }

    // Create a complementary color for text
    val textColor = if (currentColor.luminance() > 0.5f) Color.Black else Color.White
    val surfaceColor = if (currentColor.luminance() > 0.5f) {
        Color.Black.copy(alpha = 0.05f)
    } else {
        Color.White.copy(alpha = 0.1f)
    }

    // Initialize Firebase session
    LaunchedEffect(Unit) {
        viewModel.initializeFirebaseSession()
    }

    // Handle errors
    errorMessage?.let { error ->
        LaunchedEffect(error) {
            println("Error: $error")
            viewModel.clearError()
        }
    }

    // Animated background color
    val animatedBackgroundColor by animateColorAsState(
        targetValue = currentColor,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "background_color"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        animatedBackgroundColor,
                        animatedBackgroundColor.copy(alpha = 0.8f)
                    )
                )
            )
    ) {
        // Minimal App Header
        MinimalAppHeader(
            textColor = textColor,
            surfaceColor = surfaceColor,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 48.dp)
        )

        // Central expanding circles when listening
        if (isListening) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentSize(Alignment.Center)
            ) {
                CentralExpandingCircles(textColor = textColor)
            }
        }

        // Hex code display in center when not listening
        if (!isListening) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentSize(Alignment.Center)
            ) {
                Text(
                    text = currentColorHex,
                    style = MaterialTheme.typography.headlineMedium,
                    color = textColor.copy(alpha = 0.6f),
                    fontWeight = FontWeight.Light
                )
            }
        }

        // Bottom right voice button
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Status text only when not ready
                if (!isSessionInitialized) {
                    Text(
                        text = "Initializing...",
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor.copy(alpha = 0.5f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                MinimalVoiceButton(
                    isListening = isListening,
                    isEnabled = isSessionInitialized,
                    currentColor = animatedBackgroundColor,
                    textColor = textColor,
                    onClick = {
                        handleVoiceButtonClick(
                            context = context,
                            isSessionInitialized = isSessionInitialized,
                            isListening = isListening,
                            viewModel = viewModel,
                            scope = scope
                        )
                    }
                )
            }
        }
    }
}

@Composable
fun MinimalAppHeader(
    textColor: Color,
    surfaceColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Palette,
            contentDescription = null,
            tint = textColor.copy(alpha = 0.8f),
            modifier = Modifier.size(24.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = "Color Assistant",
            style = MaterialTheme.typography.titleLarge,
            color = textColor.copy(alpha = 0.8f),
            fontWeight = FontWeight.Light
        )
    }
}

@Composable
fun CentralExpandingCircles(
    textColor: Color
) {
    repeat(4) { index ->
        val delay = index * 300
        val alpha by rememberInfiniteTransition(label = "circles").animateFloat(
            initialValue = 0.6f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(2000, delayMillis = delay, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "circle_alpha_$index"
        )

        val scale by rememberInfiniteTransition(label = "circles").animateFloat(
            initialValue = 1f,
            targetValue = 4f,
            animationSpec = infiniteRepeatable(
                animation = tween(2000, delayMillis = delay, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "circle_scale_$index"
        )

        Box(
            modifier = Modifier
                .size(120.dp)
                .scale(scale)
                .background(
                    color = textColor.copy(alpha = alpha * 0.12f),
                    shape = CircleShape
                )
        )
    }
}

@Composable
fun MinimalVoiceButton(
    isListening: Boolean,
    isEnabled: Boolean,
    currentColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    val buttonColor by animateColorAsState(
        targetValue = when {
            !isEnabled -> Color.Gray.copy(alpha = 0.6f)
            isListening -> Color(0xFFFF5252)
            else -> if (currentColor.luminance() > 0.5f)
                Color.Black.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.9f)
        },
        animationSpec = tween(300),
        label = "button_color"
    )

    FloatingActionButton(
        onClick = onClick,
        modifier = Modifier.size(80.dp),
        containerColor = buttonColor,
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = 6.dp,
            pressedElevation = 8.dp
        )
    ) {
        Icon(
            imageVector = if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
            contentDescription = if (isListening) "Stop listening" else "Start listening",
            modifier = Modifier.size(32.dp),
            tint = if (buttonColor.luminance() > 0.5f) Color.Black else Color.White
        )
    }
}

private fun handleVoiceButtonClick(
    context: android.content.Context,
    isSessionInitialized: Boolean,
    isListening: Boolean,
    viewModel: ColorAssistantViewModel,
    scope: kotlinx.coroutines.CoroutineScope
) {
    if (!isSessionInitialized) {
        println("Session is not initialized!")
        return
    }

    if (ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        println("Audio permission not granted. Please grant permission.")
        return
    }

    scope.launch {
        if (!isListening) {
            viewModel.startListening()
        } else {
            viewModel.stopListening()
        }
    }
}

@Preview(showBackground = true)
@Composable
fun ModernColorAssistantPreview() {
    LiveAPIColorAssistantTheme {
        ModernColorAssistantApp()
    }
}