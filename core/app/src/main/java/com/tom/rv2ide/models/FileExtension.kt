/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.tom.rv2ide.models

import androidx.annotation.DrawableRes
import com.blankj.utilcode.util.ImageUtils
import com.tom.rv2ide.resources.R
import java.io.File

/**
 * Info about file extensions in the file tree view.
 *
 * @author Akash Yadav
 */
enum class FileExtension(val extension: String, @DrawableRes val icon: Int) {


  HTML("html", R.drawable.ic_language_html),
  CSS("css", R.drawable.ic_language_css),
  JS("js", R.drawable.ic_language_javascript),
  JKS("jks", R.drawable.ic_language_key),

  // AI Model Icons 
  BIN("bin", R.drawable.ic_language_scan),
  TFLITE("tflite", R.drawable.ic_language_network),
  ONNX("onnx", R.drawable.ic_language_network),
  PT("pt", R.drawable.ic_language_network),
  PTL("ptl", R.drawable.ic_language_network),
  GGUF("gguf", R.drawable.ic_language_network),
  TASK("task", R.drawable.ic_language_network),
  PARAM("param", R.drawable.ic_language_network),
  
  JAVA("java", R.drawable.ic_language_java),
  JAR("jar", R.drawable.ic_language_jar),
  KT("kt", R.drawable.ic_language_kotlin),
  KTS("kts", R.drawable.ic_language_kts),
  XML("xml", R.drawable.ic_language_xml),
  GRADLE("gradle", R.drawable.ic_gradle),
  JSON("json", R.drawable.ic_language_json),
  PROPERTIES("properties", R.drawable.ic_language_properties),
  APK("apk", R.drawable.ic_file_apk),
  TXT("txt", R.drawable.ic_file_txt),
  LOG("log", R.drawable.ic_file_txt),
  CPP("cpp", R.drawable.ic_language_cpp),
  H("h", R.drawable.ic_language_cpp),
  BAT("bat", R.drawable.ic_terminal),

  // Directory entries — extension is intentionally "" so forExtension() never matches them.
  // Matching is done by folder name (case-insensitive) inside Factory.forFile().
  DIRECTORY("", R.drawable.ic_folder_max),
  DIR_APP("", R.drawable.ic_folder),
  DIR_SRC("", R.drawable.ic_folder),
  DIR_RES("", R.drawable.ic_language_res_folder),
  DIR_JAVA("", R.drawable.ic_folder),
  DIR_KOTLIN("", R.drawable.ic_folder),
  DIR_GRADLE("", R.drawable.ic_folder),
  DIR_ASSETS("", R.drawable.ic_folder),
  DIR_LIBS("", R.drawable.ic_folder),
  DIR_BUILD("", R.drawable.ic_folder),
  DIR_DRAWABLE("", R.drawable.ic_folder),

  ZIP("zip", R.drawable.ic_language_zip),
  IMAGE("", R.drawable.ic_file_image),
  GRADLEW("", R.drawable.ic_terminal),
  UNKNOWN("", R.drawable.ic_file_unknown);

  /** Factory class for getting [FileExtension] instances. */
  class Factory {
    companion object {

      private const val GRADLEW_NAME = "gradlew"

      /**
       * Pre-computed, case-insensitive lookup table for file extensions.
       *
       * Entries with an empty [FileExtension.extension] are intentionally excluded:
       * they are only ever resolved via [forFile] (directory / gradlew / image),
       * never by raw extension alone.
       */
      private val EXTENSION_MAP: Map<String, FileExtension> =
          entries
              .filter { it.extension.isNotEmpty() }
              .associateBy { it.extension.lowercase() }

      /** Get [FileExtension] for the given file. */
      @JvmStatic
      fun forFile(file: File?): FileExtension {
        if (file == null) return UNKNOWN
        return when {
          file.isDirectory -> forDirectory(file.name)
          ImageUtils.isImage(file) -> IMAGE
          file.name.equals(GRADLEW_NAME, ignoreCase = true) -> GRADLEW
          else -> forExtension(file.extension)
        }
      }

      /** Resolve a directory's [FileExtension] from its folder name. */
      private fun forDirectory(name: String): FileExtension {
        return when (name.lowercase()) {
          "app" -> DIR_APP
          "src" -> DIR_SRC
          "res" -> DIR_RES
          "java" -> DIR_JAVA
          "kotlin" -> DIR_KOTLIN
          "gradle", ".gradle" -> DIR_GRADLE
          "assets" -> DIR_ASSETS
          "libs" -> DIR_LIBS
          "build" -> DIR_BUILD
          "drawable", "mipmap" -> DIR_DRAWABLE
          else -> DIRECTORY
        }
      }

      /** Get [FileExtension] for the given extension. */
      @JvmStatic
      fun forExtension(extension: String?): FileExtension {
        // To not assign IMAGE, GRADLEW and DIRECTORY in case of an empty extension,
        // we check if an extension is empty here
        if (extension.isNullOrEmpty()) {
          return UNKNOWN
        }
        return EXTENSION_MAP[extension.lowercase()] ?: UNKNOWN
      }
    }
  }
}
