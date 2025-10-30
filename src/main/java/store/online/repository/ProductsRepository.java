/*
 * Disk-backed products repository using DiskHashTableLP<Integer, Product>.
 */
package store.online.repository;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import store.online.db.DBTableMap;
import store.online.db.DBTableMap.TableHeader;
import store.online.db.FixedSizeSerializer.FixedElementSerializer;
import store.online.db.FixedSizeSerializer.IntSerializer;
import store.online.db.FixedSizeSerializer.StringSerializer;
import store.online.db.HashFunction;
import store.online.entities.Schema;
import store.online.entities.Schema.Product;
import store.online.utils.list.ArrayList;
import store.online.utils.list.List;

/**
 * 
 * @author Alfredo
 */
@Repository
public class ProductsRepository {

	private final int INITIAL_BUCKETS = 4;
	private final Path PRODUCTS_DB = Paths.get("data/products.db");

	public ProductsRepository() {

	}
	private  static final class FloatSerializer implements FixedElementSerializer<Float>{
		@Override
		public int fixedSize(){
			return 4;
		}
		@Override
		public void write(MappedByteBuffer buf, int pos, Float v){
			buf.putFloat(pos, ( v == null ? 0.0f : v));
		}
		@Override
		public Float read(MappedByteBuffer buf, int pos){
			return buf.getFloat(pos);
		}	
	}
	private static final class ProductSerializer implements FixedElementSerializer<Schema.Product>{
		private final IntSerializer intSer = new IntSerializer();
		private final FloatSerializer floatSer = new FloatSerializer();
		private final StringSerializer nameSer = new StringSerializer(64);
		private final StringSerializer imageSer = new StringSerializer(255);
		private final StringSerializer categorySer = new StringSerializer(32);
		private final StringSerializer currencySer = new StringSerializer(8);
		@Override
		public int fixedSize(){
			return 367;
		}
		@Override
		public void write(MappedByteBuffer buf, int pos, Schema.Product p){
			if(p == null){
				p = new Schema.Product();
			}
			intSer.write(buf, pos, p.id);
			floatSer.write(buf, pos + 4, p.price);
			nameSer.write(buf, pos + 8, p.name != null ? p.name : "");
			imageSer.write(buf, pos + 72, p.image != null ? p.image : "");
			categorySer.write(buf, pos + 327, p.category != null ? p.category : "");
			currencySer.write(buf, pos + 359, p.currency != null ? p.currency : "");
		}
		@Override
		public Schema.Product read(MappedByteBuffer buf, int pos){
			Schema.Product p = new Schema.Product();
			p.id = intSer.read(buf, pos);
			p.price = floatSer.read(buf, pos + 4);
			p.name = nameSer.read(buf, pos + 8);
			p.image = imageSer.read(buf, pos + 72);
			p.category = categorySer.read(buf, pos + 327);
			p.currency = currencySer.read(buf, pos + 359);
			return p;
		}
	}

	private DBTableMap<Integer, Schema.Product> open() throws IOException {
		IntSerializer keySerializer = new IntSerializer();
		ProductSerializer valueSerializer = new ProductSerializer();

		DBTableMap.EntrySerializer<Integer, Schema.Product> entrySerializer = new DBTableMap.EntrySerializer<>(keySerializer, valueSerializer);

		HashFunction<Integer> hasFunc = new HashFunction<Integer>(){
			@Override
			public int hashCode(Integer key){
				return key.hashCode();
			}
		};

		return new DBTableMap<>(
			PRODUCTS_DB,
			INITIAL_BUCKETS,
			entrySerializer,
			hasFunc
		);
	}

	/**
	 * Get one product by id
	 * 
	 * @param id
	 * @return Optional<Product>
	 */
	public Optional<Schema.Product> getProduct(int id) {
		try(var db = open()){
			Schema.Product p = db.get(id);
			return Optional.ofNullable(p);
		} catch (IOException ioe) {
			return Optional.empty();
		}
	}

		
	

	/**
	 * Return all products (simple scan via keys).
	 * 
	 * @return List<Product>
	 */
	public List<Schema.Product> getProducts() {
		try(var db = open()){
			return db.getValues();
		} catch(IOException ioe){
			return new ArrayList<>(); 
		}
	}

	/**
	 * Insert new product; returns false if id already exists.
	 * 
	 * @param p
	 * @return true if inserted
	 */
	public boolean insertProduct(Schema.Product p) {
		try(var db = open()){
			TableHeader hdr = db.header();
			int newId = hdr.serialCount();
			p.id = newId;
			db.put(p.id,p);
			return true;
		} catch(IOException ioe){
			return false; 
		}
	}

	/**
	 * Update existing product; returns false if product does not exist.
	 * 
	 * @param p
	 * @return true if updated
	 */
	public boolean updateProduct(Schema.Product p) {
		try(var db = open()){
			if(!db.containsKey(p.id)){
				return false;
			}
			db.put(p.id, p);
			return true;
		} catch(IOException ioe){
			return false; 
		}
	}

	/**
	 * Delete by id; returns true if something was removed.
	 * 
	 * @param id
	 * @return true if deleted
	 */
	public boolean deleteProduct(int id) {
		try (var db = open()) {
			return db.remove(id) != null;
		} catch (IOException ioe) {
			return false;
		}
	}

	/**
	 * Gets all the products of a given category
	 * 
	 * @param category
	 * @return List<Product>
	 */
	public List<Product> getProductsByCategory(String category) {
		List<Product> respuesta = new ArrayList<>();
		List<Product> todos = getProducts();
		for(Product articulo : todos){
			if( articulo != null && articulo.category != null && articulo.category.equals(category)){
				respuesta.add(articulo);
			}
		}
		return respuesta;
	}

	/**
	 * Searches the products that have similar name
	 * 
	 * @param name
	 * @return List<Product>
	 */
	public List<Product> searchByName(String name) {
		List<Product> respuesta = new ArrayList<>();
		if(name == null){
			return respuesta;
		}
		String query = name.trim();
		if(query.isEmpty()){
			return respuesta;
		}
		String queryLower = query.toLowerCase();
		List<Product> todos = getProducts();
		for(Product articulo : todos){
			if( articulo == null || articulo.name == null){
				continue;
			}
			String nombreArticulo = articulo.name.toLowerCase();
			if(nombreArticulo.contains(queryLower)){
				respuesta.add(articulo);
			}
		}
		return respuesta;
	}
}
