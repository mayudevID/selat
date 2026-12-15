package com.ppm.selat.core.data

import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.data.source.remote.RegionDataSource
import com.ppm.selat.core.data.source.remote.network.ApiResponse
import com.ppm.selat.core.data.source.remote.network.ApiService
import com.ppm.selat.core.data.source.remote.response.ApiDataResponse
import com.ppm.selat.core.data.source.remote.response.DistrictResponse
import com.ppm.selat.core.data.source.remote.response.ProvinceResponse
import com.ppm.selat.core.data.source.remote.response.RegencyResponse
import com.ppm.selat.core.data.source.remote.response.VillageResponse
import com.ppm.selat.core.domain.model.District
import com.ppm.selat.core.domain.model.Province
import com.ppm.selat.core.domain.model.Regency
import com.ppm.selat.core.domain.model.Village
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito

class RegionFlowTest {
    private lateinit var apiService: ApiService
    private lateinit var repository: RegionRepository

    @Before
    fun setUp() {
        apiService = Mockito.mock(ApiService::class.java)
        repository = RegionRepository(RegionDataSource(apiService))
    }

    @Test
    fun getListProvince_emitsLoadingThenMappedData() {
        runBlocking {
            Mockito.`when`(apiService.getListProvince()).thenReturn(
                ApiDataResponse(listOf(ProvinceResponse(name = "Jawa Barat", id = "32")))
            )

            val emissions = repository.getListProvince().toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertEquals(listOf(Province(name = "Jawa Barat", id = "32")), emissions[1].data)
            Mockito.verify(apiService).getListProvince()
        }
    }

    @Test
    fun getListRegency_usesProvinceIdAndDerivesParentId() {
        runBlocking {
            Mockito.`when`(apiService.getListRegency("32")).thenReturn(
                ApiDataResponse(listOf(RegencyResponse(name = "Kabupaten Bogor", id = "32.01")))
            )

            val emissions = repository.getListRegency("32").toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertEquals(
                listOf(Regency(provinceId = "32", name = "Kabupaten Bogor", id = "32.01")),
                emissions[1].data
            )
            Mockito.verify(apiService).getListRegency("32")
        }
    }

    @Test
    fun getListDistrict_usesRegencyIdAndDerivesParentId() {
        runBlocking {
            Mockito.`when`(apiService.getListDistrict("32.01")).thenReturn(
                ApiDataResponse(listOf(DistrictResponse(name = "Cibinong", id = "32.01.01")))
            )

            val emissions = repository.getListDistrict("32.01").toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertEquals(
                listOf(District(regencyId = "32.01", name = "Cibinong", id = "32.01.01")),
                emissions[1].data
            )
            Mockito.verify(apiService).getListDistrict("32.01")
        }
    }

    @Test
    fun getListVillage_usesDistrictIdAndDerivesParentId() {
        runBlocking {
            Mockito.`when`(apiService.getListVillage("32.01.01")).thenReturn(
                ApiDataResponse(listOf(VillageResponse(name = "Pondok Rajeg", id = "32.01.01.2001")))
            )

            val emissions = repository.getListVillage("32.01.01").toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertEquals(
                listOf(Village(name = "Pondok Rajeg", id = "32.01.01.2001", districtId = "32.01.01")),
                emissions[1].data
            )
            Mockito.verify(apiService).getListVillage("32.01.01")
        }
    }

    @Test
    fun emptyResponse_emitsSuccessfulEmptyList() {
        runBlocking {
            Mockito.`when`(apiService.getListProvince()).thenReturn(ApiDataResponse(emptyList()))

            val emissions = repository.getListProvince().toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertEquals(emptyList<Province>(), emissions[1].data)
        }
    }

    @Test
    fun errorResponse_emitsResourceError() {
        runBlocking {
            val regionDataSource = Mockito.mock(RegionDataSource::class.java)
            Mockito.`when`(regionDataSource.getDataProvince()).thenReturn(
                flowOf<ApiResponse<List<ProvinceResponse>>>(ApiResponse.Error("network error"))
            )
            val repositoryWithError = RegionRepository(regionDataSource)

            val emissions = repositoryWithError.getListProvince().toList()

            assertEquals(2, emissions.size)
            assertTrue(emissions[0] is Resource.Loading)
            assertTrue(emissions[1] is Resource.Error)
            assertEquals("network error", emissions[1].message)
        }
    }
}
