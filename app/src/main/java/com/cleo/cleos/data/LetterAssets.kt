package com.cleo.cleos.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
internal data class LetterBundle(val theme:EnvelopeSnapshot,val pictures:Map<String,String>)

internal class LetterAssets(private val images:ImageStore,private val resolver:ContentResolver) {
    private fun store(expected:String?=null,write:(File)->Unit):String {
        val temp=images.file("letter-"+UUID.randomUUID()+".tmp")
        try {
            write(temp)
            val name="letter-"+WorldPictureData.digest(temp)+".jpg"
            require(expected==null || name==expected)
            require(temp.length() in 1..2_000_000L)
            val dest=images.file(name)
            if(!Stationery.validAsset(dest)) check(temp.renameTo(dest))
            return name
        } finally { temp.delete() }
    }
    suspend fun pick(uri:Uri)=withContext(Dispatchers.IO) {
        val bitmap=images.decode(uri,1024)
        try { store { f -> f.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,it)) } } }
        finally { bitmap.recycle() }
    }
    suspend fun export(uri:Uri,t:EnvelopeSnapshot)=withContext(Dispatchers.IO) {
        val photos=Stationery.files(t).associateWith {
            val file=images.file(it)
            require(Stationery.validAsset(file))
            Base64.encodeToString(file.readBytes(),Base64.NO_WRAP)
        }
        val bytes=Json.encodeToString(LetterBundle.serializer(),LetterBundle(t,photos)).toByteArray()
        checkNotNull(resolver.openOutputStream(uri,"wt")).use { it.write(bytes) }
    }
    suspend fun importTheme(uri:Uri)=withContext(Dispatchers.IO) {
        val bytes=checkNotNull(resolver.openInputStream(uri)).use { input ->
            val out=java.io.ByteArrayOutputStream()
            val buffer=ByteArray(8192)
            while(true) {
                val n=input.read(buffer)
                if(n<0) break
                require(out.size()+n<=6_000_000)
                out.write(buffer,0,n)
            }
            out.toByteArray()
        }
        val bundle=Json.decodeFromString(LetterBundle.serializer(),bytes.decodeToString())
        val t=bundle.theme.copy(id="custom-"+UUID.randomUUID())
        require(EnvelopeThemes.valid(t) && Stationery.files(t).toSet()==bundle.pictures.keys)
        bundle.pictures.forEach { (name,value) ->
            val data=Base64.decode(value,Base64.NO_WRAP)
            val info=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(data,0,data.size,info)
            require(info.outMimeType=="image/jpeg" && info.outWidth in 1..1024 && info.outHeight in 1..1024)
            store(name) { it.writeBytes(data) }
        }
        t
    }
}
