package cn.shishu.study

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import cn.shishu.study.data.StudyRepository
import cn.shishu.study.ui.StudyApp

class StudyApplication : Application() {
    val repository by lazy { StudyRepository(this) }
}

class MainActivity : ComponentActivity() {
    private val model: StudyViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StudyApp(model) }
    }
}
