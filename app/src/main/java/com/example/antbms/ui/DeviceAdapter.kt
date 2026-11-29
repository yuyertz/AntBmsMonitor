package com.example.antbms.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.antbms.databinding.ItemDeviceBinding
import com.example.antbms.model.BmsDevice

class DeviceAdapter(
    private val onClick: (BmsDevice) -> Unit
) : RecyclerView.Adapter<DeviceAdapter.VH>() {

    private val items = mutableListOf<BmsDevice>()

    fun submit(list: List<BmsDevice>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemDeviceBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(private val b: ItemDeviceBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(d: BmsDevice) {
            b.tvName.text = d.name
            b.tvAddr.text = d.address
            b.tvRssi.text = "${d.rssi} dBm"
            b.root.setOnClickListener { onClick(d) }
        }
    }
}
