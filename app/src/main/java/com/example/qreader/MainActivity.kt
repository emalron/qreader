package com.example.qreader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            cameraPermissionGranted = granted
        }

    private var cameraPermissionGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraPermissionGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        if (!cameraPermissionGranted) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            MaterialTheme {
                AppRoot(cameraPermissionGranted = cameraPermissionGranted)
            }
        }
    }
}

private const val FILES_ROUTE = "files"
private const val NEW_SESSION_ROUTE = "new"
private const val SCAN_ROUTE = "scan/{filename}"

@Composable
private fun AppRoot(cameraPermissionGranted: Boolean) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = FILES_ROUTE) {
        composable(FILES_ROUTE) {
            FileListScreen(
                onCreateSession = { navController.navigate(NEW_SESSION_ROUTE) }
            )
        }
        composable(NEW_SESSION_ROUTE) {
            NewSessionScreen(
                onBack = { navController.popBackStack() },
                onStartScan = { fileName ->
                    val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8.toString())
                    navController.navigate("scan/$encoded")
                }
            )
        }
        composable(
            route = SCAN_ROUTE,
            arguments = listOf(navArgument("filename") { type = NavType.StringType })
        ) { backStack ->
            val encodedName = backStack.arguments?.getString("filename") ?: ""
            val fileName = URLDecoder.decode(encodedName, StandardCharsets.UTF_8.toString())
            ScanScreen(
                fileName = fileName,
                hasCameraPermission = cameraPermissionGranted,
                onFinish = {
                    navController.popBackStack(FILES_ROUTE, inclusive = false)
                }
            )
        }
    }
}

@Composable
private fun FileListScreen(onCreateSession: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val files = remember { mutableStateListOf<File>() }

    val refreshFiles: () -> Unit = {
        files.clear()
        files.addAll(sessionDirectory(context).listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList())
    }

    LaunchedEffect(Unit) {
        refreshFiles()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshFiles()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = onCreateSession) {
                    Text("새 파일로 스캔 시작")
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("QR 파일 목록", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            if (files.isEmpty()) {
                Text("아직 생성된 파일이 없습니다.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(files, key = { it.absolutePath }) { file ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(file.name, fontWeight = FontWeight.Bold)
                                Text("${file.length()} bytes")
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewSessionScreen(onBack: () -> Unit, onStartScan: (String) -> Unit) {
    var fileName by remember { mutableStateOf("") }

    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("새 스캔 파일 만들기", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            TextField(
                value = fileName,
                onValueChange = { fileName = it.replace("/", "") },
                label = { Text("파일 이름") },
                placeholder = { Text("예: session-2026-02-27") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onBack) { Text("취소") }
                Button(onClick = { onStartScan("${fileName.trim()}.txt") }, enabled = fileName.isNotBlank()) {
                    Text("카메라 열기")
                }
            }
        }
    }
}

@Composable
private fun ScanScreen(fileName: String, hasCameraPermission: Boolean, onFinish: () -> Unit) {
    val context = LocalContext.current
    val targetFile = remember(fileName) { File(sessionDirectory(context), fileName) }
    var lastCode by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("스캔 파일: ${targetFile.name}", style = MaterialTheme.typography.titleMedium)
        Text("저장 줄 수: $count")
        if (lastCode.isNotBlank()) {
            Text("마지막 코드: $lastCode")
        }
        if (!hasCameraPermission) {
            Text("카메라 권한이 필요합니다.")
        } else {
            QrScannerPreview(
                onScan = { qr ->
                    appendLine(targetFile, qr)
                    lastCode = qr
                    count += 1
                }
            )
        }
        Button(onClick = onFinish) {
            Text("작업 종료")
        }
    }
}

@Composable
private fun QrScannerPreview(onScan: (String) -> Unit) {
    val context = LocalContext.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    var lastProcessed by remember { mutableStateOf("") }
    var lastTimestamp by remember { mutableStateOf(0L) }

    AndroidView(
        modifier = Modifier
            .fillMaxWidth()
            .height(420.dp)
            .clickable(enabled = false) { },
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val scanner = BarcodeScanning.getClient(
                    BarcodeScannerOptions.Builder().setBarcodeFormats(
                        com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE
                    ).build()
                )

                val analyzer = ImageAnalysis.Builder().build().also { analysis ->
                    analysis.setAnalyzer(executor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage != null) {
                            val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                            scanner.process(image)
                                .addOnSuccessListener { barcodes ->
                                    val value = barcodes.firstOrNull()?.rawValue
                                    val now = System.currentTimeMillis()
                                    if (!value.isNullOrBlank() &&
                                        (value != lastProcessed || now - lastTimestamp > 1200)
                                    ) {
                                        lastProcessed = value
                                        lastTimestamp = now
                                        onScan(value)
                                    }
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        } else {
                            imageProxy.close()
                        }
                    }
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    context as ComponentActivity,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analyzer
                )
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

private fun sessionDirectory(context: Context): File {
    return File(context.filesDir, "qr_sessions").apply { mkdirs() }
}

private fun appendLine(file: File, line: String) {
    if (!file.exists()) {
        file.parentFile?.mkdirs()
        file.createNewFile()
    }
    file.appendText(line + "\n")
}
